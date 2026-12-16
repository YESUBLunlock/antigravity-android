"""Dynamic Go pclntab analyzer for RunCommandHandler.isSandboxEnabled."""

from patch_lib import elf, scan
from groups.sandbox import signatures as sig


def analyze(data):
    """Locate RunCommandHandler.isSandboxEnabled entry in the primary Go ELF."""
    secs = elf.parse_sections(data, 0)
    if ".text" not in secs:
        return {"error": "missing .text section"}
    _, text_off, _ = secs[".text"]
    pcln = scan.find_pclntab(data, 0, len(data))
    if pcln is None:
        return {"error": "missing Go pclntab"}
    if scan.find_function(data, pcln, sig.KNOWN_FUNC) is None:
        return {"error": "pclntab validation failed on %s" % sig.KNOWN_FUNC}

    text_base = scan.resolve_text_base(data, 0, text_off, pcln)
    found = scan.find_function(data, pcln, sig.TARGET_FUNC)
    if found is None:
        return {"error": "missing %s" % sig.TARGET_FUNC, "missing": True}

    entry_off, size = found
    if size < 8 or text_base + entry_off + 8 > len(data):
        return {"error": "invalid bounds for %s" % sig.TARGET_FUNC}

    fn_start = text_base + entry_off
    head = bytes(data[fn_start:fn_start + 8])
    raw = []
    patched = []
    if head == sig.RET_FALSE:
        patched.append((fn_start, sig.RET_FALSE))
    elif head[:4] == sig.EXPECTED_PROLOGUE_FIRST:
        raw.append((fn_start, sig.RET_FALSE))
    else:
        return {"error": "unexpected prologue %s in %s" % (head.hex(), sig.TARGET_FUNC)}

    return {
        "fn_entry": fn_start,
        "fn_size": size,
        "raw": raw,
        "patched": patched,
    }
