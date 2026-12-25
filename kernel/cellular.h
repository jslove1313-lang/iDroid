// SPDX-License-Identifier: GPL-3.0-or-later

// The Android phone's SIM cards, sent by the app (CellularLink.java) over the battery link
// (hostlink.h) as 'IDCL' records. ikernel keeps the latest one in the shared arena, and
// idroid-cellular (guest/cellular) reads it with sysctl("net.idroid.cellular") to show it in
// iOS's status bar. Nothing that identifies a SIM card or its user is in it.
#pragma once
#include <cstdint>

namespace idroid::cellular {

inline constexpr uint32_t kMagic = 0x4c434449;  // 'IDCL'

// A SIM card as iOS's status bar shows it: `status` and `type` are the values of iOS's
// STStatusBarDataCellularEntry (CellularMapping.java makes them from Android's).
struct Sim {
  uint8_t status;    // 0: no SIM card, 2: no service, 5: in service
  uint8_t bars;      // 0 to 4
  uint8_t type;      // the network's name: 0 none, 4 3G, 5 4G, 6 LTE, 10 5G, 11 5G+, ...
  char carrier[61];  // UTF-8, NUL-terminated
};

struct Report {
  Sim sims[2];
};
static_assert(sizeof(Report) == 128);

// Makes the shared state: once, before the first fork.
void init();

// Private iDroid ABI, not an Apple modem protocol. Android sends an entire snapshot
// ('IDCS') so reconnects and removed calls cannot leave an old ringing call behind.
inline constexpr uint32_t kCallsMagic = 0x53434449;
inline constexpr uint32_t kControlMagic = 0x41434449;  // IDCA
inline constexpr uint32_t kMaxCalls = 4;
enum CallState : uint32_t { kRinging = 1, kDialing = 2, kActive = 3, kHeld = 4, kOther = 5 };
enum CallAction : uint32_t { kPresented = 1, kAnswer = 2, kEnd = 3 };
struct Call {
  uint32_t id;       // 0 is an empty slot
  uint32_t state;
  char number[20];   // optional ASCII tel handle, NUL terminated
};
struct Calls {
  uint32_t offered;  // 1 only while iDroid is foreground and opted in
  Call calls[kMaxCalls];
};
struct Control {
  uint32_t id;
  uint32_t action;
  uint32_t reserved[2];
};
static_assert(sizeof(Call) == 28 && sizeof(Calls) == 116 && sizeof(Control) == 16);
void report_calls(const Calls& report);
void clear_calls();
bool wait_calls(uint32_t seen, int timeout_ms, Calls* out, uint32_t* generation);
bool queue_control(const Control& control);
bool take_control(Control* control);


// One pending dial request shared across guest processes; never overwrites a pending request.
bool queue_dial(const char* number);
bool take_dial(char (&number)[17]);
bool queue_sms(const char* number);
bool take_sms(char (&number)[17]);

// Keeps a report from the battery link's thread and wakes the reader. Drops an invalid one.
void report(const Report& r);

// Waits until there is a report other than number `seen` (0: any); false when there is none
// after `timeout_ms`, or when a signal ends the wait.
bool wait(uint32_t seen, int timeout_ms, Report* out, uint32_t* generation);

}  // namespace idroid::cellular
