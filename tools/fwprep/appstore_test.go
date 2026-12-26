// SPDX-License-Identifier: GPL-3.0-or-later

package main

import (
	"os"
	"path/filepath"
	"reflect"
	"testing"

	"github.com/blacktop/go-plist"
)

func TestAppStoreRepairCurrentPartialCache(t *testing.T) {
	root := t.TempDir()
	xpc := filepath.Join(root, "System/Library/xpc")
	if err := os.MkdirAll(xpc, 0o755); err != nil {
		t.Fatal(err)
	}
	cache := filepath.Join(xpc, "launchd.plist")
	store := map[string]any{
		"Label":        "com.apple.appstored",
		"Program":      "/usr/libexec/appstored",
		"RunAtLoad":    true,
		"KeepAlive":    true,
		"MachServices": map[string]any{"test.store": true},
	}
	cryptex := map[string]any{
		"Label":   "com.apple.itunesstored",
		"Program": appCryptexPrefix + "usr/libexec/itunesstored",
	}
	other := map[string]any{"Label": "com.apple.chronod", "Program": "/usr/libexec/chronod"}
	own := map[string]any{"Label": "dev.idroid.example", "RunAtLoad": true}
	original := map[string]any{"LaunchDaemons": map[string]any{
		"store": store, "cryptex": cryptex, "other": other,
		"drm": map[string]any{"Label": "com.apple.fairplayd.H2"},
	}}
	live := map[string]any{"LaunchDaemons": map[string]any{"other": other, "own": own},
		"AppExtensions": map[string]any{"example": true}}
	origPath := cache + ".orig"
	origBytes, err := plist.Marshal(original, plist.BinaryFormat)
	if err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(origPath, origBytes, 0o644); err != nil {
		t.Fatal(err)
	}
	liveBytes, err := plist.Marshal(live, plist.BinaryFormat)
	if err != nil {
		t.Fatal(err)
	}
	if err := writeLaunchdCache(cache, liveBytes); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(xpc, ".launchd.pruned"), []byte(launchdPruneStamp(root)), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := pruneLaunchdCache(root); err != nil {
		t.Fatal(err)
	}
	jobs, ok := binaryLaunchdJobs(cache)
	if !ok {
		t.Fatal("cache unreadable")
	}
	restored, ok := jobs["store"].(map[string]any)
	if !ok || restored["RunAtLoad"] != nil || restored["KeepAlive"] != nil ||
		!reflect.DeepEqual(restored["MachServices"], store["MachServices"]) {
		t.Fatalf("bad restored Store job: %#v", restored)
	}
	if jobs["cryptex"] != nil || jobs["drm"] != nil || !reflect.DeepEqual(jobs["own"], own) ||
		!reflect.DeepEqual(jobs["other"], other) {
		t.Fatalf("unrelated or unavailable job changed: %#v", jobs)
	}
	doc, err := readStorePlist(cache)
	if err != nil || !reflect.DeepEqual(doc["AppExtensions"], live["AppExtensions"]) {
		t.Fatalf("AppExtensions changed: %v", err)
	}
	before, err := os.Stat(cache)
	if err != nil {
		t.Fatal(err)
	}
	if err := pruneLaunchdCache(root); err != nil {
		t.Fatal(err)
	}
	after, err := os.Stat(cache)
	if err != nil || !os.SameFile(before, after) {
		t.Fatalf("unchanged cache rewritten: %v", err)
	}
	got, err := os.ReadFile(origPath)
	if err != nil || string(got) != string(origBytes) {
		t.Fatal("original firmware cache changed")
	}
}

func TestAppStoreRepairNoOriginalStoreJobs(t *testing.T) {
	root := t.TempDir()
	cache := filepath.Join(root, "launchd.plist")
	original := map[string]any{"LaunchDaemons": map[string]any{"other": map[string]any{"Label": "com.apple.chronod"}}}
	raw, err := plist.Marshal(original, plist.BinaryFormat)
	if err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(cache+".orig", raw, 0o644); err != nil {
		t.Fatal(err)
	}
	if err := writeLaunchdCache(cache, raw); err != nil {
		t.Fatal(err)
	}
	jobs, _ := binaryLaunchdJobs(cache)
	if err := repairAppStoreJobs(cache, cache+".orig", jobs, true); err != nil {
		t.Fatal(err)
	}
	got, err := os.ReadFile(cache)
	if err != nil || string(got) != string(raw) {
		t.Fatal("missing original Store jobs were synthesized")
	}
}

func TestAppStoreRepairCompletenessDetectsMissingNativeJobs(t *testing.T) {
	jobs := map[string]any{}
	for _, label := range appStoreNativeLabels {
		jobs[label] = map[string]any{"Label": label, "MachServices": map[string]any{label + ".xpc": true}}
	}
	if !hasAllAppStoreJobs(jobs) {
		t.Fatal("complete native App Store job set was reported incomplete")
	}
	delete(jobs, "com.apple.appstored")
	if hasAllAppStoreJobs(jobs) {
		t.Fatal("incomplete native App Store job set was reported complete")
	}
}

func TestAppStoreRepairMissingLoginJobsWithCompleteStore(t *testing.T) {
	root := t.TempDir()
	cache := filepath.Join(root, "launchd.plist")
	live := map[string]any{}
	original := map[string]any{}
	for _, label := range appStoreNativeLabels {
		job := map[string]any{"Label": label, "MachServices": map[string]any{label + ".xpc": true}}
		live[label] = job
		original[label] = job
	}
	// Keep any existing job exactly as it is; restore the missing original only.
	existing := map[string]any{"Label": "com.apple.appleaccountd", "MachServices": map[string]any{"existing.account": true}}
	live["account"] = existing
	original["account"] = map[string]any{"Label": "com.apple.appleaccountd", "MachServices": map[string]any{"original.account": true}}
	original["akd"] = map[string]any{
		"Label": "com.apple.akd", "Program": "/usr/libexec/akd", "RunAtLoad": true,
		"KeepAlive": true, "LaunchEvents": map[string]any{"example": true},
		"MachServices": map[string]any{"test.authkit": true},
	}
	original["imagent"] = map[string]any{
		"Label": "com.apple.imagent", "MachServices": map[string]any{"com.apple.hsa-authentication-server": true},
	}
	original["agent"] = map[string]any{
		"Label":   "com.apple.AuthenticationServicesCore.AuthenticationServicesAgent",
		"Program": appCryptexPrefix + "usr/libexec/AuthenticationServicesAgent",
	}
	original["drm"] = map[string]any{"Label": "com.apple.fairplayd.H2"}
	original["fraud"] = map[string]any{"Label": "com.apple.frauddefensed"}
	original["trust"] = map[string]any{"Label": "com.apple.trustd"}
	marshal := func(jobs map[string]any) []byte {
		b, err := plist.Marshal(map[string]any{"LaunchDaemons": jobs}, plist.BinaryFormat)
		if err != nil {
			t.Fatal(err)
		}
		return b
	}
	orig := marshal(original)
	if err := os.WriteFile(cache+".orig", orig, 0o644); err != nil {
		t.Fatal(err)
	}
	if err := writeLaunchdCache(cache, marshal(live)); err != nil {
		t.Fatal(err)
	}
	if err := repairAppStoreJobs(cache, cache+".orig", live, false); err != nil {
		t.Fatal(err)
	}
	jobs, ok := binaryLaunchdJobs(cache)
	if !ok || !hasAllAppStoreJobs(jobs) {
		t.Fatal("existing store jobs lost")
	}
	akd, ok := jobs["akd"].(map[string]any)
	if !ok || akd["RunAtLoad"] != nil || akd["KeepAlive"] != nil || akd["LaunchEvents"] != nil ||
		!reflect.DeepEqual(akd["MachServices"], original["akd"].(map[string]any)["MachServices"]) {
		t.Fatalf("missing or incorrect native akd job: %#v", akd)
	}
	if !reflect.DeepEqual(jobs["imagent"], original["imagent"]) || !reflect.DeepEqual(jobs["account"], existing) {
		t.Fatal("native verification service was not restored or existing account job was changed")
	}
	if jobs["agent"] != nil || jobs["drm"] != nil || jobs["fraud"] != nil || jobs["trust"] != nil {
		t.Fatal("unavailable or unrelated jobs were restored")
	}
	if err := repairAppStoreJobs(cache, cache+".orig", jobs, true); err != nil {
		t.Fatal(err)
	}
	jobs, _ = binaryLaunchdJobs(cache)
	if !reflect.DeepEqual(jobs["agent"], original["agent"]) {
		t.Fatal("native AuthenticationServicesAgent was not restored after App cryptex became available")
	}
	got, err := os.ReadFile(cache + ".orig")
	if err != nil || string(got) != string(orig) {
		t.Fatal("original cache changed")
	}
}
