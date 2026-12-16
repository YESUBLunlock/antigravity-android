"""
crash_suppressor.py - Bypasses preinit CPU feature check and preinit atomic flag
initialization for ARMv8.0-A CPUs (without hardware LSE atomics).

Uses position-independent AArch64 instruction decoding within the primary ELF
.text section so the patch survives adrp/ldr/add immediate shifts across
upstream language_server builds (2.11.0, 2.41.1, and future builds).
"""
import os
import struct
import sys
from typing import Tuple, Dict, Any, List, Union

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
PATCHES_ROOT = os.path.dirname(os.path.dirname(SCRIPT_DIR))
sys.path.insert(0, os.path.join(PATCHES_ROOT, "engine"))

import elf_scanner

# Patched CPU feature check: b +0x64 ; 7x nop (32 bytes)
REPLACEMENT_CPU = bytes.fromhex("190000141f2003d51f2003d51f2003d51f2003d51f2003d51f2003d51f2003d5")

# CPU check tail invariant instructions (bytes +12..+32):
#   mvn w9, w8 ; tst x9, x10 ; b.ne +0x5c ; tbz w8, #7, ... ; tbz w8, #10, ...
_CPU_TAIL = bytes.fromhex("e903282a3f010aeae1020054e8033836e8045036")
_MOV_W10_8300 = 0x5290600A

# Preinit atomic core sequence (16 bytes at +8..+24 after adrp x8; add x8, x8, #imm):
#   mov w9, #1 ; ldaddal x9, x8, [x8] ; cbz x8, +8 ; ret
_ATOMIC_RAW_CORE = bytes.fromhex("290080520801e9f8480000b4c0035fd6")
# Patched replacement prefix (20 bytes at +8..+28):
#   ldr x9, [x8] ; mov w10, #1 ; cbz x9, +8 ; ret ; str x10, [x8]
_ATOMIC_PATCH_PREFIX = bytes.fromhex("090140f92a008052490000b4c0035fd60a0100f9")
_NOP_INSN = 0xD503201F


def _is_adrp_reg(insn: int, reg: int) -> bool:
    return (insn & 0x9F00001F) == (0x90000000 | (reg & 0x1F))


def _is_add_imm_reg(insn: int, rd: int, rn: int) -> bool:
    # ADD Xd, Xn, #imm12{, lsl #12}
    return (insn & 0xFF8003FF) == (0x91000000 | ((rn & 0x1F) << 5) | (rd & 0x1F))


def _decode_adrp_target(pc: int, insn: int) -> int:
    immlo = (insn >> 29) & 0x3
    immhi = (insn >> 5) & 0x7FFFF
    imm = (immhi << 2) | immlo
    if imm & (1 << 20):
        imm -= (1 << 21)
    return (pc & ~0xFFF) + (imm << 12)


def _decode_add_imm12(insn: int) -> int:
    imm12 = (insn >> 10) & 0xFFF
    shift = (insn >> 22) & 0x1
    return imm12 << (12 if shift else 0)


def _encode_adr(rd: int, delta: int) -> bytes:
    if delta < -(1 << 20) or delta >= (1 << 20):
        raise ValueError(f"ADR delta out of range: {delta}")
    u = delta & ((1 << 21) - 1)
    immlo = u & 0x3
    immhi = (u >> 2) & 0x7FFFF
    insn = 0x10000000 | (immlo << 29) | (immhi << 5) | (rd & 0x1F)
    return struct.pack("<I", insn)


def _primary_text_bounds(data: Union[bytes, bytearray, memoryview]) -> Tuple[int, int]:
    bases = elf_scanner.find_elf_headers(data)
    if bases:
        text = elf_scanner.get_text_section(data, bases[0])
        if text is not None:
            return text[0], text[0] + text[1]
    return 0, len(data)


def _scan_cpu(data: Union[bytes, bytearray, memoryview], start: int, end: int) -> Tuple[List[int], List[int]]:
    raw: List[int] = []
    pos = start
    while True:
        pos = data.find(_CPU_TAIL, pos, end)
        if pos == -1:
            break
        cand = pos - 12
        if cand >= start:
            i0, i1, i2 = struct.unpack_from("<III", data, cand)
            # adrp x19, <page> ; mov w10, #0x8300 ; ldr x8, [x19, #imm]
            if _is_adrp_reg(i0, 19) and i1 == _MOV_W10_8300 and (i2 & 0xFFC003FF) == 0xF9400268:
                raw.append(cand)
        pos += 4

    patched: List[int] = []
    pos = start
    while True:
        pos = data.find(REPLACEMENT_CPU, pos, end)
        if pos == -1:
            break
        patched.append(pos)
        pos += len(REPLACEMENT_CPU)

    return raw, patched


def _scan_atomic(data: Union[bytes, bytearray, memoryview], start: int, end: int) -> Tuple[List[Tuple[int, bytes]], List[int]]:
    raw: List[Tuple[int, bytes]] = []
    pos = start
    while True:
        pos = data.find(_ATOMIC_RAW_CORE, pos, end)
        if pos == -1:
            break
        cand = pos - 8
        if cand >= start and pos + 24 <= end:
            i0, i1 = struct.unpack_from("<II", data, cand)
            if _is_adrp_reg(i0, 8) and _is_add_imm_reg(i1, 8, 8):
                next0 = struct.unpack_from("<I", data, pos + 16)[0]
                if next0 == _NOP_INSN:
                    # Layout A (2.11.0): nop immediately after ret -> replace [+8..+28]
                    raw.append((pos, _ATOMIC_PATCH_PREFIX))
                elif pos + 24 <= end:
                    next1 = struct.unpack_from("<I", data, pos + 20)[0]
                    # Layout B (2.41.1): adrp x0, <page> ; add x0, x0, #lo12
                    if _is_adrp_reg(next0, 0) and _is_add_imm_reg(next1, 0, 0):
                        pc_adrp = pos + 16
                        target = _decode_adrp_target(pc_adrp, next0) + _decode_add_imm12(next1)
                        # New `adr x0` sits at pc_adrp + 4 (right after `str x10, [x8]`)
                        adr_bytes = _encode_adr(0, target - (pc_adrp + 4))
                        raw.append((pos, _ATOMIC_PATCH_PREFIX + adr_bytes))
        pos += 4

    patched: List[int] = []
    pos = start
    while True:
        pos = data.find(_ATOMIC_PATCH_PREFIX, pos, end)
        if pos == -1:
            break
        cand = pos - 8
        if cand >= start:
            i0, i1 = struct.unpack_from("<II", data, cand)
            if _is_adrp_reg(i0, 8) and _is_add_imm_reg(i1, 8, 8):
                patched.append(pos)
        pos += 4

    return raw, patched


def apply(data: bytearray, verify: bool = False, dry_run: bool = False, allow_missing: bool = False) -> Tuple[bool, Dict[str, Any]]:
    t_start, t_end = _primary_text_bounds(data)
    raw_cpu, repl_cpu = _scan_cpu(data, t_start, t_end)
    raw_atomic, repl_atomic = _scan_atomic(data, t_start, t_end)

    info = {
        "name": "failfast_cpu_and_atomic",
        "cpu_raw": [hex(x) for x in raw_cpu],
        "cpu_patched": [hex(x) for x in repl_cpu],
        "atomic_raw": [hex(off) for off, _ in raw_atomic],
        "atomic_patched": [hex(x) for x in repl_atomic]
    }

    cpu_total = len(raw_cpu) + len(repl_cpu)
    atomic_total = len(raw_atomic) + len(repl_atomic)

    if cpu_total == 0 or atomic_total == 0:
        if allow_missing:
            info["status"] = "skipped_missing"
            return True, info
        info["status"] = "missing_signature"
        return False, info

    if cpu_total != 1 or atomic_total != 1:
        info["status"] = f"unexpected_count_cpu{cpu_total}_atomic{atomic_total}"
        return False, info

    if verify:
        v_ok = (len(raw_cpu) == 0 and len(repl_cpu) == 1 and len(raw_atomic) == 0 and len(repl_atomic) == 1)
        info["status"] = "verified" if v_ok else "unverified"
        return v_ok, info

    if len(raw_cpu) == 0 and len(raw_atomic) == 0:
        info["status"] = "already_patched"
        return True, info

    if not dry_run:
        for pos in raw_cpu:
            data[pos:pos + len(REPLACEMENT_CPU)] = REPLACEMENT_CPU
        for pos, repl in raw_atomic:
            data[pos:pos + len(repl)] = repl
        info["status"] = "patched"
    else:
        info["status"] = "dry_run"

    return True, info
