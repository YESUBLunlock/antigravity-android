"""
enterprise_auth.py - Patches account eligibility / region gate inside
PersonalAuthValidator.Validate:
  ldrb w<Rval>, [x<Rbase>, #8] ; tbz w<Rval>, #0, <exit>
    -> mov w<Rval>, #1 ; strb w<Rval>, [x<Rbase>, #8]

Uses pclntab to locate PersonalAuthValidator.Validate directly (register-agnostic
across Go compiler versions, supporting both x0/w3 in 2.11.0 and x3/w4 in 2.41.1),
with legacy regex fallback if pclntab is unavailable.
"""
import os
import re
import struct
import sys
from typing import Tuple, Dict, Any, List

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
PATCHES_ROOT = os.path.dirname(os.path.dirname(SCRIPT_DIR))
sys.path.insert(0, os.path.join(PATCHES_ROOT, "engine"))

import elf_scanner
import pclntab_scanner

FUNC_NAME = "google3/third_party/jetski/language_server/auth_client/authclient.(*PersonalAuthValidator).Validate"

# Legacy regex fallback (2.11.0: x0/w3)
_ARM64_TBZ_W3_BIT0 = rb"[\x03\x23\x43\x63\x83\xa3\xc3\xe3]..\x36"
_ARM64_TOKEN_SETUP = rb"(?:....){1,2}\x03\x10\x06\xa9"
SIG_MGR_RAW = re.compile(rb"(\x03\x20\x40\x39" + _ARM64_TBZ_W3_BIT0 + _ARM64_TOKEN_SETUP + rb")", re.S)
SIG_MGR_PATCHED = re.compile(rb"(\x23\x00\x80\x52\x03\x20\x00\x39" + _ARM64_TOKEN_SETUP + rb")", re.S)
REPL_MGR_LEGACY = b"\x23\x00\x80\x52\x03\x20\x00\x39"
EXPECTED_COUNT = 1


def _encode_patch(rbase: int, rval: int) -> bytes:
    """Encode `mov w<rval>, #1 ; strb w<rval>, [x<rbase>, #8]`."""
    mov_w_1 = 0x52800020 | (rval & 0x1F)
    strb_w = 0x39002000 | ((rbase & 0x1F) << 5) | (rval & 0x1F)
    return struct.pack("<II", mov_w_1, strb_w)


def _has_token_store_after(data: bytes, offset: int, end: int, rbase: int, rval: int) -> bool:
    """Check if `stp x<rval>, x<any>, [x<rbase>, #0x60]` follows within 1..2 instructions."""
    for step in (1, 2):
        pos = offset + 8 + step * 4
        if pos + 4 > end:
            break
        insn = struct.unpack_from("<I", data, pos)[0]
        # stp xt, xt2, [xn, #0x60]: 0xA9060000 | (xt2 << 10) | (xn << 5) | xt
        if (insn & 0xFFFF83FF) == (0xA9060000 | ((rbase & 0x1F) << 5) | (rval & 0x1F)):
            return True
    return False


def _scan_in_func(data: bytes) -> Tuple[List[Tuple[int, bytes]], List[int]]:
    """Locate raw and patched gate sites inside PersonalAuthValidator.Validate."""
    raw: List[Tuple[int, bytes]] = []
    pat: List[int] = []

    bases = elf_scanner.find_elf_headers(data)
    if not bases:
        return raw, pat

    base = bases[0]
    region_end = bases[1] if len(bases) > 1 else len(data)
    text = elf_scanner.get_text_section(data, base)
    if text is None:
        return raw, pat
    text_off, text_sz = text
    pcln = pclntab_scanner.find_pclntab(data, base, region_end)
    if pcln is None:
        return raw, pat

    found = pclntab_scanner.find_function(data, pcln, FUNC_NAME)
    if found is None:
        return raw, pat

    entry_off, size = found
    if size <= 16:
        return raw, pat

    go_text = pclntab_scanner.resolve_go_text_start(data, text_off, text_sz, pcln)
    start = go_text + entry_off
    end = min(start + size, len(data))

    for off in range(start, end - 12, 4):
        i0, i1 = struct.unpack_from("<II", data, off)

        # Raw: ldrb w<rval>, [x<rbase>, #8] ; tbz w<rval>, #0, <imm>
        if (i0 & 0xFFFFFC00) == 0x39402000:
            rval = i0 & 0x1F
            rbase = (i0 >> 5) & 0x1F
            if (i1 & 0xFFF8001F) == (0x36000000 | rval):
                if _has_token_store_after(data, off, end, rbase, rval):
                    raw.append((off, _encode_patch(rbase, rval)))

        # Patched: mov w<rval>, #1 ; strb w<rval>, [x<rbase>, #8]
        if (i0 & 0xFFFFFFE0) == 0x52800020 and (i1 & 0xFFFFFC00) == 0x39002000:
            rval = i0 & 0x1F
            if (i1 & 0x1F) == rval:
                rbase = (i1 >> 5) & 0x1F
                if _has_token_store_after(data, off, end, rbase, rval):
                    pat.append(off)

    return raw, pat


def scan(data: bytes) -> Tuple[List[int], List[int]]:
    raw_pairs, pat = _scan_in_func(data)
    if raw_pairs or pat:
        return [off for off, _ in raw_pairs], pat
    raw = [m.start(1) for m in SIG_MGR_RAW.finditer(data)]
    pat_legacy = [m.start(1) for m in SIG_MGR_PATCHED.finditer(data)]
    return raw, pat_legacy


def apply(data: bytearray, verify: bool = False, dry_run: bool = False, allow_missing: bool = False) -> Tuple[bool, Dict[str, Any]]:
    raw_pairs, pat = _scan_in_func(data)
    if not raw_pairs and not pat:
        raw_legacy = [m.start(1) for m in SIG_MGR_RAW.finditer(data)]
        raw_pairs = [(off, REPL_MGR_LEGACY) for off in raw_legacy]
        pat = [m.start(1) for m in SIG_MGR_PATCHED.finditer(data)]

    total = len(raw_pairs) + len(pat)

    info = {
        "name": "enterprise_auth_gate",
        "expected": EXPECTED_COUNT,
        "raw_count": len(raw_pairs),
        "patched_count": len(pat),
        "raw_offsets": [hex(off) for off, _ in raw_pairs],
        "patched_offsets": [hex(x) for x in pat]
    }

    if total == 0:
        if allow_missing:
            info["status"] = "skipped_missing"
            return True, info
        info["status"] = "missing_signature"
        return False, info

    if total != EXPECTED_COUNT:
        info["status"] = f"unexpected_count_{total}"
        return False, info

    if verify:
        ok = (len(raw_pairs) == 0 and len(pat) == EXPECTED_COUNT)
        info["status"] = "verified" if ok else "unverified"
        return ok, info

    if len(raw_pairs) == 0:
        info["status"] = "already_patched"
        return True, info

    if not dry_run:
        for off, repl in raw_pairs:
            data[off:off + len(repl)] = repl
        info["status"] = "patched"
    else:
        info["status"] = "dry_run"

    return True, info
