#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Fail closed if Linux produced anything except a signed arm64 iOS executable."""
import hashlib
import struct
import sys
from pathlib import Path

# Mach-O load-command / CodeDirectory layouts: LLVM's BinaryFormat/MachO.h,
# documented Mach-O link-edit format. The verifier checks the bytes, not just
# the presence of a signature load command.
MH_MAGIC_64 = 0xFEEDFACF
CPU_TYPE_ARM64 = 0x0100000C
MH_EXECUTE = 2
LC_LOAD_DYLIB = 0xC
LC_LOAD_DYLINKER = 0xE
LC_CODE_SIGNATURE = 0x1D
LC_BUILD_VERSION = 0x32
LC_MAIN = 0x80000028
PLATFORM_IOS = 2
CSMAGIC_EMBEDDED_SIGNATURE = 0xFADE0CC0
CSMAGIC_CODEDIRECTORY = 0xFADE0C02
CS_ADHOC = 0x2

REQUIRED_LIBRARIES = {
    "/usr/lib/libSystem.B.dylib",
    "/usr/lib/libobjc.A.dylib",
    "/System/Library/Frameworks/Foundation.framework/Foundation",
    "/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation",
    "/System/Library/Frameworks/CallKit.framework/CallKit",
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def verify(data):
    require(len(data) >= 32, "truncated Mach-O")
    magic, cpu, subtype, kind, ncmds, cmd_bytes, flags, _ = struct.unpack_from("<8I", data)
    require((magic, cpu, subtype & 0xFFFFFF, kind) ==
            (MH_MAGIC_64, CPU_TYPE_ARM64, 0, MH_EXECUTE), "not an arm64 executable")
    require(flags & 0x200000, "executable is not PIE")
    end = 32 + cmd_bytes
    require(end <= len(data) and ncmds <= cmd_bytes // 8, "truncated load commands")
    libraries = set()
    platform = None
    signature = None
    entry = None
    dyld = None
    pos = 32
    for _ in range(ncmds):
        require(pos + 8 <= end, "truncated load command header")
        cmd, length = struct.unpack_from("<II", data, pos)
        require(length >= 8 and pos + length <= end, "invalid load command")
        if cmd in (LC_LOAD_DYLIB, LC_LOAD_DYLINKER):
            require(length >= 12, "truncated load path")
            name_off, = struct.unpack_from("<I", data, pos + 8)
            require(8 <= name_off < length, "invalid dylib name")
            name = data[pos + name_off:pos + length].split(b"\0", 1)[0].decode("ascii")
            if cmd == LC_LOAD_DYLIB:
                libraries.add(name)
            else:
                dyld = name
        elif cmd == LC_BUILD_VERSION:
            require(length >= 24, "truncated build version")
            platform, = struct.unpack_from("<I", data, pos + 8)
        elif cmd == LC_CODE_SIGNATURE:
            require(length >= 16, "truncated signature command")
            signature = struct.unpack_from("<II", data, pos + 8)
        elif cmd == LC_MAIN:
            require(length >= 24, "truncated main command")
            entry, = struct.unpack_from("<Q", data, pos + 8)
        pos += length
    require(pos == end and platform == PLATFORM_IOS, "executable is not for iOS")
    require(dyld == "/usr/lib/dyld" and entry and entry < len(data), "missing dyld or main")
    require(REQUIRED_LIBRARIES <= libraries, f"missing runtime imports: {REQUIRED_LIBRARIES - libraries}")
    require(signature is not None, "no ad-hoc signature")
    sigoff, sigsize = signature
    require(end <= sigoff and sigsize >= 12 and sigoff + sigsize <= len(data), "invalid signature bounds")
    superblob = data[sigoff:sigoff + sigsize]
    magic, length, count = struct.unpack_from(">III", superblob)
    require(magic == CSMAGIC_EMBEDDED_SIGNATURE and
            12 + count * 8 <= length <= len(superblob), "invalid signature superblob")
    cd = None
    for i in range(count):
        slot, offset = struct.unpack_from(">II", superblob, 12 + i * 8)
        if slot == 0:
            require(offset + 44 <= length, "truncated code directory")
            magic, cdlen = struct.unpack_from(">II", superblob, offset)
            require(magic == CSMAGIC_CODEDIRECTORY and 44 <= cdlen <= length - offset,
                    "invalid code directory")
            cd = superblob[offset:offset + cdlen]
            break
    require(cd is not None, "missing primary code directory")
    _, _, _, flags, hash_off, _, _, count, code_limit = struct.unpack_from(">9I", cd)
    hash_size, hash_type, _, page_log = struct.unpack_from(">4B", cd, 36)
    require(flags & CS_ADHOC and (hash_size, hash_type) == (32, 2), "not an ad-hoc SHA-256 signature")
    require(12 <= page_log <= 16 and code_limit == sigoff, "invalid code signing page range")
    page = 1 << page_log
    require(count == (code_limit + page - 1) // page and
            hash_off >= 44 and hash_off + count * hash_size <= len(cd), "invalid code hash table")
    for i in range(count):
        actual = hashlib.sha256(data[i * page:min((i + 1) * page, code_limit)]).digest()
        expected = cd[hash_off + i * hash_size:hash_off + (i + 1) * hash_size]
        require(actual == expected, f"code signature hash mismatch at page {i}")
    print(f"Verified iOS arm64 Mach-O, {count} signed pages, CallKit/Foundation runtime imports")


if __name__ == "__main__":
    verify(Path(sys.argv[1]).read_bytes())
