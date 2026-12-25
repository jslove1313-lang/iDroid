// SPDX-License-Identifier: GPL-3.0-or-later

#include "cellular.h"

#include <atomic>
#include <cstring>
#include <ctime>
#include <new>

#include "shm.h"
#include "log.h"

namespace idroid::cellular {
namespace {

struct Shared {
  shm::Lock lock;
  std::atomic<uint32_t> generation{0};  // of `latest`, and what the reader waits on
  Report latest{};
  char pending_dial[17]{};
  char pending_sms[17]{};
  std::atomic<uint32_t> calls_generation{0};
  Calls calls{};
  Control controls[16]{};
  uint32_t controls_count = 0;
};
Shared* g_shared = nullptr;

bool valid(const Sim& s) {
  return (s.status == 0 || s.status == 2 || s.status == 5) && s.bars <= 4 && s.type <= 15 &&
         memchr(s.carrier, 0, sizeof s.carrier);
}

int64_t boottime_ns() {
  timespec ts{};
  clock_gettime(CLOCK_BOOTTIME, &ts);
  return int64_t{ts.tv_sec} * 1000000000 + ts.tv_nsec;
}

}  // namespace

void init() { g_shared = new (shm::alloc(sizeof(Shared))) Shared(); }

// A single pending request in the arena shared by guest processes.
bool queue_dial(const char* number) {
  if (!g_shared || !number) return false;
  size_t len = strlen(number);
  size_t start = number[0] == '+' ? 1 : 0;
  if (len < start + 7 || len > start + 15) return false;
  for (size_t i = start; i < len; ++i)
    if (number[i] < '0' || number[i] > '9') return false;
  shm::Hold hold(g_shared->lock);
  if (g_shared->pending_dial[0]) return false;
  memcpy(g_shared->pending_dial, number, len + 1);
  return true;
}

bool take_dial(char (&number)[17]) {
  if (!g_shared) return false;
  shm::Hold hold(g_shared->lock);
  if (!g_shared->pending_dial[0]) return false;
  memcpy(number, g_shared->pending_dial, sizeof number);
  memset(g_shared->pending_dial, 0, sizeof g_shared->pending_dial);
  return true;
}

bool queue_sms(const char* number) {
  if (!g_shared || !number) return false;
  size_t len = strlen(number);
  size_t start = number[0] == '+' ? 1 : 0;
  if (len < start + 7 || len > start + 15) return false;
  for (size_t i = start; i < len; ++i)
    if (number[i] < '0' || number[i] > '9') return false;
  shm::Hold hold(g_shared->lock);
  if (g_shared->pending_sms[0]) return false;
  memcpy(g_shared->pending_sms, number, len + 1);
  return true;
}

bool take_sms(char (&number)[17]) {
  if (!g_shared) return false;
  shm::Hold hold(g_shared->lock);
  if (!g_shared->pending_sms[0]) return false;
  memcpy(number, g_shared->pending_sms, sizeof number);
  memset(g_shared->pending_sms, 0, sizeof g_shared->pending_sms);
  return true;
}

void report(const Report& r) {
  if (!g_shared || !valid(r.sims[0]) || !valid(r.sims[1])) return;
  uint32_t generation = 0;
  bool changed = false;
  {
    shm::Hold hold(g_shared->lock);
    const Report& old = g_shared->latest;
    changed = memcmp(&old, &r, sizeof r) != 0;
    g_shared->latest = r;
    generation = g_shared->generation.fetch_add(1, std::memory_order_release) + 1;
  }
  // Do not log carrier identifiers or subscriber data. Only state transitions.
  if (changed) {
    ::idroid::logf("idroid-cellular: SIM state changed generation=%u sim0(status=%u,bars=%u,type=%u) sim1(status=%u,bars=%u,type=%u)",
                   generation, r.sims[0].status, r.sims[0].bars, r.sims[0].type,
                   r.sims[1].status, r.sims[1].bars, r.sims[1].type);
  }
  shm::futex_wake_all(&g_shared->generation);
}

bool wait(uint32_t seen, int timeout_ms, Report* out, uint32_t* generation) {
  if (!g_shared) return false;
  const int64_t deadline = boottime_ns() + int64_t{timeout_ms} * 1000000;
  for (;;) {
    const uint32_t now = g_shared->generation.load(std::memory_order_acquire);
    if (now != 0 && now != seen) break;
    const int64_t left = deadline - boottime_ns();
    bool interrupted = false;
    if (left <= 0 || !shm::wait(&g_shared->generation, now, left, &interrupted) || interrupted)
      return false;
  }
  shm::Hold hold(g_shared->lock);
  *out = g_shared->latest;
  *generation = g_shared->generation.load(std::memory_order_relaxed);
  return true;
}

void report_calls(const Calls& r) {
  if (!g_shared || r.offered > 1) return;
  for (uint32_t i = 0; i < kMaxCalls; ++i) {
    const Call& call = r.calls[i];
    if (!call.id) {
      if (call.state || call.number[0]) return;
      continue;
    }
    if (!r.offered || call.state < kRinging || call.state > kOther) return;
    const char* end = static_cast<const char*>(memchr(call.number, 0, sizeof call.number));
    if (!end) return;
    for (const char* p = call.number; p < end; ++p)
      if ((*p < '0' || *p > '9') && !(p == call.number && *p == '+')) return;
    for (uint32_t j = 0; j < i; ++j)
      if (r.calls[j].id == call.id) return;
  }
  {
    shm::Hold hold(g_shared->lock);
    g_shared->calls = r;
    // Commands for calls not offered in this snapshot must not survive it.
    uint32_t kept = 0;
    for (uint32_t i = 0; i < g_shared->controls_count; ++i)
      for (const Call& call : r.calls)
        if (call.id && call.id == g_shared->controls[i].id)
          g_shared->controls[kept++] = g_shared->controls[i];
    g_shared->controls_count = kept;
    g_shared->calls_generation.fetch_add(1, std::memory_order_release);
  }
  shm::futex_wake_all(&g_shared->calls_generation);
}

void clear_calls() { report_calls(Calls{}); }

bool wait_calls(uint32_t seen, int timeout_ms, Calls* out, uint32_t* generation) {
  if (!g_shared) return false;
  const int64_t deadline = boottime_ns() + int64_t{timeout_ms} * 1000000;
  for (;;) {
    uint32_t now = g_shared->calls_generation.load(std::memory_order_acquire);
    if (now != 0 && now != seen) break;
    const int64_t left = deadline - boottime_ns();
    bool interrupted = false;
    if (left <= 0 || !shm::wait(&g_shared->calls_generation, now, left, &interrupted) || interrupted)
      return false;
  }
  shm::Hold hold(g_shared->lock);
  *out = g_shared->calls;
  *generation = g_shared->calls_generation.load(std::memory_order_relaxed);
  return true;
}

bool queue_control(const Control& c) {
  if (!g_shared || !c.id || c.reserved[0] || c.reserved[1] ||
      c.action < kPresented || c.action > kEnd) return false;
  shm::Hold hold(g_shared->lock);
  if (!g_shared->calls.offered) return false;
  for (const Call& call : g_shared->calls.calls) {
    if (call.id != c.id) continue;
    if (c.action == kAnswer && call.state != kRinging) return false;
    for (uint32_t i = 0; i < g_shared->controls_count; ++i)
      if (g_shared->controls[i].id == c.id && g_shared->controls[i].action == c.action) return true;
    if (g_shared->controls_count == 16) return false;
    g_shared->controls[g_shared->controls_count++] = c;
    return true;
  }
  return false;
}

bool take_control(Control* c) {
  if (!g_shared) return false;
  shm::Hold hold(g_shared->lock);
  if (!g_shared->controls_count) return false;
  *c = g_shared->controls[0];
  --g_shared->controls_count;
  memmove(g_shared->controls, g_shared->controls + 1,
          g_shared->controls_count * sizeof(Control));
  return true;
}

}  // namespace idroid::cellular
