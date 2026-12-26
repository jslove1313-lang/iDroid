#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Write minimal TAPI import descriptions for the public interfaces used by call-ui.m.

The entries are symbol names and their public library install names, not code or
SDK files. Nothing from these stubs is executed or embedded as a library in the
APK; the actual libraries are supplied by the iOS runtime already in iDroid.
See ios-api.h and https://lld.llvm.org/MachO/index.html.
"""
from pathlib import Path
import sys

# Mach-O linker names (including the leading underscore for C symbols).
LIBRARIES = {
    "System": (
        "/usr/lib/libSystem.B.dylib", [],
        """dyld_stub_binder ___error _sysctlbyname _strnlen _strerror _exit
        _dispatch_async _dispatch_main _dispatch_get_global_queue __dispatch_main_q
        __Unwind_Resume
        __NSConcreteStackBlock __NSConcreteGlobalBlock _Block_object_assign
        _Block_object_dispose _Block_copy _Block_release
        _memcpy _memmove _memset _bzero ___memcpy_chk ___memmove_chk ___memset_chk
        ___stack_chk_guard ___stack_chk_fail ___assert_rtn""".split(), []
    ),
    "objc": (
        "/usr/lib/libobjc.A.dylib", ["NSObject"],
        """_objc_msgSend _objc_msgSendSuper2 _objc_alloc _objc_allocWithZone
        _objc_alloc_init _objc_opt_new _objc_opt_class _objc_opt_isKindOfClass
        _objc_opt_respondsToSelector _objc_opt_self _objc_retain _objc_release
        _objc_autorelease _objc_retainBlock _objc_retainAutorelease
        _objc_retainAutoreleasedReturnValue _objc_autoreleaseReturnValue
        _objc_retainAutoreleaseReturnValue _objc_claimAutoreleasedReturnValue
        _objc_unsafeClaimAutoreleasedReturnValue _objc_storeStrong
        _objc_autoreleasePoolPush _objc_autoreleasePoolPop _objc_enumerationMutation
        _objc_setProperty_nonatomic _objc_setProperty_nonatomic_copy
        _objc_setProperty_atomic _objc_setProperty_atomic_copy _objc_getProperty
        _objc_loadWeakRetained _objc_storeWeak _objc_destroyWeak _objc_copyWeak
        _objc_initWeak _objc_moveWeak _objc_begin_catch _objc_end_catch
        _objc_exception_throw _objc_exception_rethrow ___objc_personality_v0 _objc_ehtype_vtable
        __objc_empty_cache __objc_empty_vtable""".split(), []
    ),
    "Foundation": (
        "/System/Library/Frameworks/Foundation.framework/Foundation",
        ["NSString", "NSConstantString", "NSNumber", "NSArray", "NSDictionary", "NSMutableDictionary",
         "NSSet", "NSMutableSet", "NSUUID", "NSError", "NSException", "NSDate"],
        ["_NSLog"], ["NSException"]
    ),
    "CoreFoundation": (
        "/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation", [],
        ["___CFConstantStringClassReference"], []
    ),
    "CallKit": (
        "/System/Library/Frameworks/CallKit.framework/CallKit",
        ["CXProvider", "CXProviderConfiguration", "CXHandle", "CXCallUpdate",
         "CXAction", "CXCallAction", "CXAnswerCallAction", "CXEndCallAction"],
        [], []
    ),
}


def main(out):
    out.mkdir(parents=True, exist_ok=True)
    for name, (path, classes, symbols, eh_types) in LIBRARIES.items():
        lines = [
            "--- !tapi-tbd", "tbd-version: 4", "targets: [ arm64-ios ]",
            f"install-name: '{path}'", "exports:", "  - targets: [ arm64-ios ]",
        ]
        for key, values in (
            ("symbols", symbols), ("objc-classes", classes), ("objc-eh-types", eh_types),
        ):
            if values:
                lines.append(f"    {key}: [ " + ", ".join(values) + " ]")
        lines.append("...")
        (out / (name + ".tbd")).write_text("\n".join(lines) + "\n")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
