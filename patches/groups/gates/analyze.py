"""Pure signature and pclntab analysis for the eligibility and voice gate patches."""

import struct

from groups.gates import signatures as sig
from patch_lib import elf, scan


def _pcln_context(data):
    """Return (text_off, text_sz, text_base, pcln) or None."""
    text = elf.parse_text_section(data, 0)
    if text is None:
        return None
    text_off, text_sz = text
    pcln = scan.find_pclntab(data, 0, len(data))
    if pcln is None:
        return None
    text_base = scan.resolve_text_base(data, 0, text_off, pcln)
    return text_off, text_sz, text_base, pcln


def _resolve_func(data, ctx, func_name):
    """Return (file_off, size) for func_name inside .text, or None."""
    if ctx is None:
        return None
    text_off, text_sz, text_base, pcln = ctx
    found = scan.find_function(data, pcln, func_name)
    if found is None:
        return None
    entry_off, size = found
    target = text_base + entry_off
    if not (text_off <= target < text_off + text_sz):
        return None
    return target, size


def _has_token_store_after(data, offset, end, rbase, rval):
    """Check if `stp x<rval>, x<any>, [x<rbase>, #0x60]` follows within 1..2 insns."""
    for step in (1, 2):
        pos = offset + 8 + step * 4
        if pos + 4 > end:
            break
        insn = struct.unpack_from("<I", data, pos)[0]
        if (insn & 0xFFFF83FF) == (0xA9060000 | ((rbase & 0x1F) << 5) | (rval & 0x1F)):
            return True
    return False


def _analyze_manager(data, ctx):
    """Locate raw (offset, repl_bytes) and patched offset sites in PersonalAuthValidator.Validate."""
    raw_pairs = []
    pat_offs = []
    fn = _resolve_func(data, ctx, sig.MANAGER_FUNC)
    if fn is not None:
        start, size = fn
        end = min(start + size, len(data))
        for off in range(start, end - 12, 4):
            i0, i1 = struct.unpack_from("<II", data, off)
            # Raw: ldrb w<rval>, [x<rbase>, #8] ; tbz w<rval>, #0, <imm>
            if (i0 & 0xFFFFFC00) == 0x39402000:
                rval = i0 & 0x1F
                rbase = (i0 >> 5) & 0x1F
                if (i1 & 0xFFF8001F) == (0x36000000 | rval):
                    if _has_token_store_after(data, off, end, rbase, rval):
                        raw_pairs.append((off, sig.encode_mgr_patch(rbase, rval)))
            # Patched: mov w<rval>, #1 ; strb w<rval>, [x<rbase>, #8]
            if (i0 & 0xFFFFFFE0) == 0x52800020 and (i1 & 0xFFFFFC00) == 0x39002000:
                rval = i0 & 0x1F
                if (i1 & 0x1F) == rval:
                    rbase = (i1 >> 5) & 0x1F
                    if _has_token_store_after(data, off, end, rbase, rval):
                        pat_offs.append(off)
    if not raw_pairs and not pat_offs:
        raw_pairs = [(m.start(), sig.REPL_MGR_LEGACY) for m in sig.SIG_MGR_LEGACY.finditer(data)]
        pat_offs = [m.start() for m in sig.PATCHED_MGR_LEGACY.finditer(data)]
    return raw_pairs, pat_offs


def _analyze_entry_func(data, ctx, func_name, repl_bytes):
    """Check whether func_name entry is raw Go stack prologue or already patched."""
    raw = []
    pat = []
    fn = _resolve_func(data, ctx, func_name)
    if fn is None:
        return raw, pat
    start, size = fn
    if size < len(repl_bytes) or start + len(repl_bytes) > len(data):
        return raw, pat
    head = bytes(data[start:start + len(repl_bytes)])
    if head == repl_bytes:
        pat.append(start)
    elif head[:4] == sig.GO_STACK_PROLOGUE_FIRST:
        raw.append(start)
    return raw, pat


def analyze(data):
    """Return a dict with raw/patched site offsets. Pure, no IO."""
    ctx = _pcln_context(data)

    raw_free_tier, pat_free_tier = _analyze_entry_func(
        data, ctx, sig.FREE_TIER_FUNC, sig.RET_NIL)

    raw_mgr_pairs, pat_mgr = _analyze_manager(data, ctx)
    raw_vrel, pat_vrel = _analyze_entry_func(
        data, ctx, sig.VOICE_RELAY_FUNC, sig.RET_TRUE)
    raw_vall, pat_vall = _analyze_entry_func(
        data, ctx, sig.VOICE_ALLOWED_FUNC, sig.RET_TRUE)

    raw_vc1 = [m.start() for m in sig.SIG_VOICE_CFG_S1.finditer(data)]
    pat_vc1 = [m.start() for m in sig.PATCHED_VOICE_CFG_S1.finditer(data)]

    raw_vc2 = [m.start() for m in sig.SIG_VOICE_CFG_S2.finditer(data)]
    vc2_fn = _resolve_func(data, ctx, sig.VOICE_CFG_S2_TARGET_FUNC)
    vc2_target = vc2_fn[0] if vc2_fn is not None else None
    pat_vc2 = []
    stale_vc2 = []
    for m in sig.PATCHED_VOICE_CFG_S2.finditer(data):
        off = m.start()
        if vc2_target is not None:
            expected = sig.build_voice_cfg_s2_repl(off, vc2_target)
            if bytes(data[off:off + len(expected)]) == expected:
                pat_vc2.append(off)
            else:
                stale_vc2.append(off)
        else:
            pat_vc2.append(off)

    return {
        "raw_free_tier": raw_free_tier,
        "pat_free_tier": pat_free_tier,
        "raw_mgr_pairs": raw_mgr_pairs,
        "raw_mgr": [off for off, _ in raw_mgr_pairs],
        "pat_mgr": pat_mgr,
        "raw_vrel": raw_vrel,
        "pat_vrel": pat_vrel,
        "raw_vall": raw_vall,
        "pat_vall": pat_vall,
        "raw_vc1": raw_vc1,
        "pat_vc1": pat_vc1,
        "raw_vc2": raw_vc2,
        "pat_vc2": pat_vc2,
        "stale_vc2": stale_vc2,
        "vc2_target": vc2_target,
    }
