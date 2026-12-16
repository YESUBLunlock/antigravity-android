"""
disable_sandbox.py - Forces RunCommandHandler.isSandboxEnabled() to return false
on Android.

On Android, language_server is executed via the glibc loader (libloader.so), so
/proc/self/exe resolves to libloader.so and Linux unprivileged namespaces /
seccomp-unotify sandboxing fails with `fork/exec .../libloader.so: invalid
argument` (Issues #40/#41). Patching the leaf method prologue to `mov x0, xzr; ret`
unconditionally disables desktop Linux sandboxing while keeping the Android app
sandbox intact.
"""
import os
import sys
from typing import Tuple, Dict, Any

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
PATCHES_ROOT = os.path.dirname(os.path.dirname(SCRIPT_DIR))
sys.path.insert(0, os.path.join(PATCHES_ROOT, "engine"))

import elf_scanner
import pclntab_scanner

FUNC_NAME = "google3/third_party/jetski/cortex/handlers/handlers.(*RunCommandHandler).isSandboxEnabled"
# Expected leaf prologue: ldr x1, [x0] ; cbz x1, ...
_EXPECTED_FIRST_INSN = bytes.fromhex("010040f9")
# Replacement: mov x0, xzr ; ret
_RET_FALSE = bytes.fromhex("e0031faac0035fd6")


def apply(data: bytearray, verify: bool = False, dry_run: bool = False, allow_missing: bool = False) -> Tuple[bool, Dict[str, Any]]:
    bases = elf_scanner.find_elf_headers(data)
    if not bases:
        return False, {"name": "disable_sandbox", "error": "no_elf_found"}

    base = bases[0]
    region_end = bases[1] if len(bases) > 1 else len(data)
    text = elf_scanner.get_text_section(data, base)
    if text is None:
        return False, {"name": "disable_sandbox", "error": "no_text_section"}

    text_off, text_sz = text
    pcln = pclntab_scanner.find_pclntab(data, base, region_end)
    if pcln is None:
        return False, {"name": "disable_sandbox", "error": "no_pclntab"}

    found = pclntab_scanner.find_function(data, pcln, FUNC_NAME)
    info: Dict[str, Any] = {"name": "disable_sandbox", "func": FUNC_NAME}
    if found is None:
        if allow_missing:
            info["status"] = "skipped_missing"
            return True, info
        info["status"] = "missing_signature"
        return False, info

    entry_off, size = found
    if size < 8:
        info["status"] = "invalid_func_size"
        return False, info

    go_text = pclntab_scanner.resolve_go_text_start(data, text_off, text_sz, pcln)
    start = go_text + entry_off
    info["offset"] = hex(start)
    head = bytes(data[start:start + 8])

    if head == _RET_FALSE:
        info["status"] = "verified" if verify else "already_patched"
        return True, info

    if verify:
        info["status"] = "unverified"
        return False, info

    if head[:4] != _EXPECTED_FIRST_INSN:
        info["status"] = f"unexpected_prologue_{head.hex()}"
        return False, info

    if not dry_run:
        data[start:start + len(_RET_FALSE)] = _RET_FALSE
        info["status"] = "patched"
    else:
        info["status"] = "dry_run"

    return True, info
