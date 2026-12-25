// SPDX-License-Identifier: GPL-3.0-or-later

#include "cellular.h"

#include <atomic>
#include <cstring>
#include <ctime>
#include <new>

#include "shm.h"
#include "log.h"
#include "iokit.h"

namespace idroid::cellular {
namespace {

struct Shared {
  shm::Lock lock;
  std::atomic<uint32_t> generation{0};  // of `latest`, and what the reader waits on
  Report latest{};
  char pending_dial[17]{};
  char pending_sms[17]{};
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
    iokit::cellular_state_changed(generation);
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

}  // namespace idroid::cellular
