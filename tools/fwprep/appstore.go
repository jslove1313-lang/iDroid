// SPDX-License-Identifier: GPL-3.0-or-later

package main

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"github.com/blacktop/go-plist"
)

// These are the existing on-demand App Store jobs kept by launchdReenabledLabels.
// Restore only firmware definitions, never substitute an authentication or DRM service.
var appStoreNativeLabels = []string{
	"com.apple.amsaccountsd",
	"com.apple.appstored",
	"com.apple.itunesstored",
	"com.apple.jetpackassetd",
}

// The normal phone pruning policy already permits these native authentication jobs.
// Restore missing definitions only; do not alter a present job or fabricate credentials.
var appStoreLoginLabels = []string{
	"com.apple.accountsd",
	"com.apple.akd",
	"com.apple.appleaccountd",
	"com.apple.appleidsetupd",
	"com.apple.apsd",
	"com.apple.imagent",
	"com.apple.identityservicesd",
	"com.apple.cdpd",
	"com.apple.ctkd",
	"com.apple.adid",
	"com.apple.AuthenticationServicesCore.AuthenticationServicesAgent",
}

func storeAndLoginLabels() []string {
	return append(append([]string{}, appStoreNativeLabels...), appStoreLoginLabels...)
}

func hasAllAppStoreJobs(jobs map[string]any) bool {
	found := appStoreJobsByLabel(jobs)
	for _, label := range appStoreNativeLabels {
		if found[label] == nil {
			return false
		}
	}
	return true
}

func appStoreJobsByLabel(jobs map[string]any) map[string]map[string]any {
	return nativeJobsByLabel(jobs, appStoreNativeLabels)
}

func nativeJobsByLabel(jobs map[string]any, labels []string) map[string]map[string]any {
	out := map[string]map[string]any{}
	for _, raw := range jobs {
		job, ok := raw.(map[string]any)
		if !ok {
			continue
		}
		label, _ := job["Label"].(string)
		for _, wanted := range labels {
			if label == wanted {
				out[label] = job
				break
			}
		}
	}
	return out
}

func readStorePlist(path string) (map[string]any, error) {
	raw, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var doc map[string]any
	_, err = plist.Unmarshal(raw, &doc)
	return doc, err
}

// An apparently current cache may be partially populated even when its binary plist
// and checksum are valid. Restore missing Store jobs from the original firmware only;
// preserve unrelated jobs, package state, authentication settings and hardware gating.
func repairAppStoreJobs(cachePath, origPath string, live map[string]any, appCryptex bool) error {
	labels := storeAndLoginLabels()
	current := nativeJobsByLabel(live, labels)
	if len(current) == len(labels) {
		return nil
	}
	orig, err := readStorePlist(origPath)
	if err != nil {
		return err
	}
	originalJobs, ok := orig["LaunchDaemons"].(map[string]any)
	if !ok {
		return fmt.Errorf("original launchd cache lacks LaunchDaemons")
	}
	missing := map[string]any{}
	for key, raw := range originalJobs {
		job, ok := raw.(map[string]any)
		if !ok {
			continue
		}
		label, _ := job["Label"].(string)
		for _, wanted := range labels {
			if label == wanted && current[label] == nil {
				if _, occupied := live[key]; !occupied {
					missing[key] = job
				}
			}
		}
	}
	// Apply exactly the normal pruning rules, including the absent App cryptex guard.
	pruneLaunchdDocWith(map[string]any{"LaunchDaemons": missing}, false, appCryptex, false)
	if len(missing) == 0 {
		return nil
	}
	doc, err := readStorePlist(cachePath)
	if err != nil {
		return err
	}
	jobs, ok := doc["LaunchDaemons"].(map[string]any)
	if !ok {
		return fmt.Errorf("live launchd cache lacks LaunchDaemons")
	}
	for key, job := range missing {
		jobs[key] = job
	}
	out, err := plist.Marshal(doc, plist.BinaryFormat)
	if err != nil {
		return err
	}
	if err := writeLaunchdCache(cachePath, out); err != nil {
		return err
	}
	restored := nativeJobsByLabel(missing, labels)
	for _, label := range labels {
		if restored[label] != nil {
			fmt.Fprintf(os.Stderr, "fwprep: appstore restored native job %s\n", label)
		}
	}
	return nil
}

func appStoreBundleLocation(root string) string {
	for _, dir := range []string{"Applications", "System/Applications", "private/preboot/Cryptexes/App/Applications", "private/preboot/Cryptexes/App/System/Applications", "private/var/staged_system_apps"} {
		if id, err := appBundleID(filepath.Join(root, dir, "AppStore.app")); err == nil && id == "com.apple.AppStore" {
			return dir
		}
	}
	bundles := filepath.Join(root, "private/var/containers/Bundle/Application")
	if dir := existingBundleContainers(bundles)["com.apple.AppStore"]; dir != "" {
		if id, err := appBundleID(filepath.Join(dir, "AppStore.app")); err == nil && id == "com.apple.AppStore" {
			return "bundle container"
		}
	}
	return "not located"
}

// Report only local readiness; this does not contact Apple, start jobs, record
// credentials or claim that the guest is eligible to authenticate or install apps.
func appleIdentityTreeHasNode(dt *dtNode, name string) bool {
	if dt == nil {
		return false
	}
	if raw, ok := dt.prop("name"); ok && cstr(raw) == name {
		return true
	}
	for _, child := range dt.children {
		if appleIdentityTreeHasNode(child, name) {
			return true
		}
	}
	return false
}

func reportAppleIdentityReadiness(root string) {
	dir := filepath.Join(root, "System/Library/Caches/idroid")
	identity, err := os.ReadFile(filepath.Join(dir, "identity"))
	if err != nil {
		fmt.Fprintf(os.Stderr, "fwprep: apple-identity identity-file=unavailable err=%v\\n", err)
	} else {
		fields := map[string]string{}
		for _, line := range strings.Split(string(identity), "\\n") {
			if k, v, ok := strings.Cut(line, "="); ok {
				fields[k] = v
			}
		}
		fmt.Fprintf(os.Stderr, "fwprep: apple-identity model=%s board=%s target=%s\\n",
			fields["machine"], fields["board"], fields["target_type"])
	}
	dt, _, err := readDeviceTree(filepath.Join(dir, registryTree))
	if err != nil {
		fmt.Fprintf(os.Stderr, "fwprep: apple-identity devicetree=unavailable err=%v\\n", err)
		return
	}
	model, _ := dt.prop("model")
	compatible, _ := dt.prop("compatible")
	serial, _ := dt.prop("serial-number")
	mlb, _ := dt.prop("mlb-serial-number")
	chip, _ := dt.prop("unique-chip-id")
	sep := appleIdentityTreeHasNode(dt, "sep")
	fmt.Fprintf(os.Stderr, "fwprep: apple-identity tree-model=%s compatible=%s serial-present=%t mlb-present=%t unique-chip-id-present=%t sep-node-present=%t\\n",
		cstr(model), cstr(compatible), len(serial) > 1, len(mlb) > 1, len(chip) > 0, sep)
	fmt.Fprintln(os.Stderr, "fwprep: apple-identity hardware-trust=unverified (a firmware SEP node does not establish hardware credentials)")
}

func reportAppStoreReadiness(root string) {
	reportAppleIdentityReadiness(root)
	fmt.Fprintf(os.Stderr, "fwprep: appstore native bundle=%s app-cryptex=%t\n", appStoreBundleLocation(root), hasAppCryptex(root))
	jobs, ok := binaryLaunchdJobs(filepath.Join(root, "System/Library/xpc/launchd.plist"))
	if !ok {
		fmt.Fprintln(os.Stderr, "fwprep: appstore launchd cache unreadable")
		return
	}
	disabled, disabledErr := readStorePlist(filepath.Join(root, "private/var/db/com.apple.xpc.launchd/disabled.plist"))
	// Core trust jobs are diagnostic-only. Keep the native authentication policy intact.
	labels := append(storeAndLoginLabels(), "com.apple.securityd", "com.apple.trustd")
	byLabel := map[string]map[string]any{}
	for _, raw := range jobs {
		if job, ok := raw.(map[string]any); ok {
			if label, ok := job["Label"].(string); ok {
				byLabel[label] = job
			}
		}
	}
	for _, label := range labels {
		job := byLabel[label]
		if job == nil {
			fmt.Fprintf(os.Stderr, "fwprep: appstore %s job=missing\n", label)
			continue
		}
		program := jobProgram(job)
		relative := strings.TrimPrefix(program, "/")
		if strings.HasPrefix(program, appCryptexPrefix) {
			relative = "private/preboot/Cryptexes/App/" + strings.TrimPrefix(program, appCryptexPrefix)
		}
		_, err := os.Stat(filepath.Join(root, relative))
		services, _ := job["MachServices"].(map[string]any)
		override := "unknown"
		if disabledErr == nil {
			if disabled[label] == true {
				override = "disabled"
			} else {
				override = "not disabled"
			}
		}
		fmt.Fprintf(os.Stderr, "fwprep: appstore %s job=present executable-visible=%t mach-services=%d override=%s\n", label, program != "" && err == nil, len(services), override)
	}
}
