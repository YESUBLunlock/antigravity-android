"""Byte signatures and pclntab targets for eligibility and voice gate patches.

HARD RULE: never touch the `w2` shape (channelz `(*ChannelTrace).clear`) and
never apply unscoped register/branch byte regexes outside Go pclntab bounds.
Both free-tier eligibility (`checkFreeTierEligibility`) and Manager auth
(`(*PersonalAuthValidator).Validate`) as well as Voice relay/allowed gates
are resolved strictly by symbol name via Go pclntab.
"""

import re
import struct

# --- Free-tier eligibility gate (pclntab entry -> return nil) --------------
# checkFreeTierEligibility returns *ValidationResult in x0 (nil = eligible).
FREE_TIER_FUNC = (
    "google3/third_party/jetski/language_server/auth_client/authclient."
    "checkFreeTierEligibility"
)
RET_NIL = bytes.fromhex("e0031faac0035fd6")  # mov x0, xzr ; ret

# --- Manager / PersonalAuthValidator gate ---------------------------------
MANAGER_FUNC = (
    "google3/third_party/jetski/language_server/auth_client/authclient."
    "(*PersonalAuthValidator).Validate"
)
# Legacy regex fallback (x0/w3)
_ARM64_TBZ_W3_BIT0 = rb"[\x03\x23\x43\x63\x83\xa3\xc3\xe3]..\x36"
_ARM64_TOKEN_SETUP = rb"(?:....){1,2}\x03\x10\x06\xa9"
SIG_MGR_LEGACY = re.compile(rb"(\x03\x20\x40\x39" + _ARM64_TBZ_W3_BIT0 + _ARM64_TOKEN_SETUP + rb")", re.S)
PATCHED_MGR_LEGACY = re.compile(rb"(\x23\x00\x80\x52\x03\x20\x00\x39" + _ARM64_TOKEN_SETUP + rb")", re.S)
REPL_MGR_LEGACY = b"\x23\x00\x80\x52\x03\x20\x00\x39"  # mov w3,#1 ; strb w3,[x0,#8]


def encode_mgr_patch(rbase, rval):
    """Encode `mov w<rval>, #1 ; strb w<rval>, [x<rbase>, #8]`."""
    mov_w_1 = 0x52800020 | (rval & 0x1F)
    strb_w = 0x39002000 | ((rbase & 0x1F) << 5) | (rval & 0x1F)
    return struct.pack("<II", mov_w_1, strb_w)


# --- Voice relay & allowed gates (pclntab entry -> return true) -----------
VOICE_RELAY_FUNC = (
    "google3/third_party/jetski/language_server/language_server."
    "(*Server).isVoiceRelayEnabled"
)
VOICE_ALLOWED_FUNC = (
    "google3/third_party/jetski/language_server/language_server."
    "(*Server).isVoiceAllowedIn"
)
# Expected Go stack-check prologue: ldr x16, [x28, #0x10]
GO_STACK_PROLOGUE_FIRST = bytes.fromhex("900b40f9")
# Replacement: orr x0, xzr, #1 ; ret  (return true)
RET_TRUE = bytes.fromhex("e00340b2c0035fd6")

# --- Voice instructions ResolveRequestAgentConfig -------------------------
# Site 1 (12 bytes):
REPL_VOICE_CFG_S1 = bytes.fromhex("690000374a0a00b403000014")
SIG_VOICE_CFG_S1 = re.compile(re.escape(bytes.fromhex("6a0a00b4890000362a0a00b4")), re.S)
PATCHED_VOICE_CFG_S1 = re.compile(re.escape(REPL_VOICE_CFG_S1), re.S)

# Site 2 (24 bytes): mov x0,xzr ; orr x1,xzr,#1 ; mov x2,xzr ; BL <buildProductAPICustomAgentSpec> ; str x0,[sp,#0x138] ; b -0x58
# The BL target is resolved dynamically from Go pclntab (no fixed offsets).
VOICE_CFG_S2_TARGET_FUNC = (
    "google3/third_party/jetski/language_server/language_server."
    "(*Server).buildProductAPICustomAgentSpec"
)
VOICE_CFG_S2_BL_OFFSET = 12
REPL_VOICE_CFG_S2_PREFIX = bytes.fromhex("e0031faae10340b2e2031faa")
REPL_VOICE_CFG_S2_SUFFIX = bytes.fromhex("e09f00f9eaffff17")
SIG_VOICE_CFG_S2 = re.compile(re.escape(bytes.fromhex("e99740f9c90400b5e9a340f9690000b5e3031faa23000014")), re.S)
PATCHED_VOICE_CFG_S2 = re.compile(
    re.escape(REPL_VOICE_CFG_S2_PREFIX) + rb"(.{3}[\x94-\x97])" + re.escape(REPL_VOICE_CFG_S2_SUFFIX),
    re.S,
)


def build_voice_cfg_s2_repl(site_off, target_off):
    """Build the 24-byte Site 2 replacement with exact PC-relative BL encoding."""
    bl_off = site_off + VOICE_CFG_S2_BL_OFFSET
    delta = target_off - bl_off
    if delta % 4 != 0 or not (-0x08000000 <= delta < 0x08000000):
        raise ValueError("BL target out of AArch64 range: site=%#x target=%#x" % (site_off, target_off))
    bl_word = 0x94000000 | ((delta >> 2) & 0x03FFFFFF)
    return REPL_VOICE_CFG_S2_PREFIX + struct.pack("<I", bl_word) + REPL_VOICE_CFG_S2_SUFFIX
