// SPDX-License-Identifier: GPL-3.0-or-later

// kernel/cellular.cpp: the report of the phone's SIM cards. A reader gets the latest one it
// does not have, waits for the next and is woken by it; an invalid report changes nothing.
#include <cstdio>
#include <cstring>
#include <thread>
#include <unistd.h>

#include "../../kernel/cellular.h"
#include "../../kernel/shm.h"

using namespace idroid;

static int failures = 0;

static void check(bool ok, const char* what) {
  printf("%s: %s\n", what, ok ? "ok" : "FAILED");
  if (!ok) ++failures;
}

int main() {
  shm::init();
  cellular::init();
  cellular::Report got{};
  uint32_t n = 0;
  check(!cellular::wait(0, 0, &got, &n), "no report before the first");

  cellular::Report one{};
  one.sims[0] = {5, 3, 6, "Carrier"};
  cellular::report(one);
  check(cellular::wait(0, 0, &got, &n) && !memcmp(&got, &one, sizeof one), "the first report");
  const uint32_t first = n;
  check(!cellular::wait(first, 20, &got, &n), "none newer than the one the reader has");

  cellular::Report bad[] = {one, one, one, one};
  bad[0].sims[1].status = 1;
  bad[1].sims[0].bars = 5;
  bad[2].sims[0].type = 16;
  memset(bad[3].sims[1].carrier, 'x', sizeof bad[3].sims[1].carrier);
  for (const cellular::Report& r : bad) cellular::report(r);
  check(!cellular::wait(first, 0, &got, &n), "invalid reports are dropped");

  cellular::Report two = one;
  two.sims[1] = {2, 0, 0, "Other"};
  std::thread later([&] {
    usleep(50000);
    cellular::report(two);
  });
  check(cellular::wait(first, 5000, &got, &n) && n != first && !memcmp(&got, &two, sizeof two),
        "the next report wakes the reader");
  later.join();
  // No call is presented until Android has published a snapshot.
  cellular::Calls calls{};
  uint32_t callGeneration = 0;
  check(!cellular::wait_calls(0, 0, &calls, &callGeneration), "no call snapshot before first");
  cellular::Calls ringing{};
  ringing.offered = 1;
  ringing.calls[0] = {42, cellular::kRinging, "+821012341234"};
  cellular::report_calls(ringing);
  check(cellular::wait_calls(0, 0, &calls, &callGeneration) &&
        !memcmp(&calls, &ringing, sizeof calls), "real call state transported to guest");
  check(!cellular::queue_control({99, cellular::kEnd, {0, 0}}), "unknown call cannot be controlled");
  check(!cellular::queue_control({42, 99, {0, 0}}), "unknown action rejected");
  check(!cellular::queue_control({42, cellular::kAnswer, {1, 0}}), "malformed action rejected");
  check(cellular::queue_control({42, cellular::kPresented, {0, 0}}), "native UI acknowledgment queued");
  check(cellular::queue_control({42, cellular::kPresented, {0, 0}}), "duplicate acknowledgment coalesced");
  check(cellular::queue_control({42, cellular::kAnswer, {0, 0}}), "answer queued");
  cellular::Control control{};
  check(cellular::take_control(&control) && control.id == 42 && control.action == cellular::kPresented,
        "acknowledgment first");
  check(cellular::take_control(&control) && control.action == cellular::kAnswer,
        "answer second");
  check(!cellular::take_control(&control), "no duplicate host command");

  cellular::Calls invalid = ringing;
  invalid.calls[1] = ringing.calls[0];
  cellular::report_calls(invalid);
  check(!cellular::wait_calls(callGeneration, 0, &calls, &n), "duplicate call IDs rejected");
  invalid = ringing;
  memset(invalid.calls[0].number, '1', sizeof invalid.calls[0].number);
  cellular::report_calls(invalid);
  check(!cellular::wait_calls(callGeneration, 0, &calls, &n), "unterminated handle rejected");

  ringing.calls[0].state = cellular::kActive;
  cellular::report_calls(ringing);
  check(!cellular::queue_control({42, cellular::kAnswer, {0, 0}}), "active call cannot be answered again");
  check(cellular::queue_control({42, cellular::kEnd, {0, 0}}), "end queued");
  cellular::clear_calls();
  check(!cellular::take_control(&control), "disconnect clears pending commands");
  check(cellular::wait_calls(callGeneration, 0, &calls, &n) && calls.offered == 0 && !calls.calls[0].id,
        "disconnect clears shown calls");
  check(!cellular::queue_control({42, cellular::kEnd, {0, 0}}), "stale action rejected");
  return failures ? 1 : 0;
}
