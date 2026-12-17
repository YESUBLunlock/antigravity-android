"""Eligibility and voice gate patch (optional, enabled via --region-bypass).

Strategy (adaptive, pclntab + signature based, no fixed offsets):

  1. Free-tier    : `authclient.checkFreeTierEligibility` (resolved via Go pclntab)
                    -> `mov x0, xzr ; ret` (nil *ValidationResult = eligible).
  2. Manager auth : `authclient.(*PersonalAuthValidator).Validate` (resolved via
                    Go pclntab, register-agnostic across x0/w3 and x3/w4)
                    -> `mov w<rval>, #1 ; strb w<rval>, [x<rbase>, #8]`.
  3. Voice gates  : `(*Server).isVoiceRelayEnabled` and `(*Server).isVoiceAllowedIn`
                    (resolved via Go pclntab) -> `orr x0, xzr, #1 ; ret`.
  4. Voice config : `ResolveRequestAgentConfig` Sites 1 & 2 (dynamic BL resolution
                    to `(*Server).buildProductAPICustomAgentSpec`).

Fail-closed: raw + already-patched site counts must equal EXPECTED_COUNTS.
"""

import sys

from patch_lib import cli as _cli
from patch_lib import module_base as base
from patch_lib.report import hex_list
from groups.gates import signatures as sig
from groups.gates.analyze import analyze

GROUP_ID = "eligibility"
GROUP = "eligibility"
FILE = "gates"
DESCRIPTION = (
    "Force eligibility/auth/voice gate bits "
    "(checkFreeTierEligibility + PersonalAuthValidator + VoiceRelay + VoiceConfig)."
)
EXPECTED_COUNTS = {
    "free_tier": 1,
    "manager": 1,
    "voice_relay": 1,
    "voice_allowed": 1,
    "voice_cfg_s1": 1,
    "voice_cfg_s2": 1,
}
TAG = "patch_gates"


def run(target_path, verify=False, dry_run=False, allow_missing=False, log=print):
    """Apply / check the eligibility and voice gate patch. Returns (ok, report)."""
    report = base.new_report(
        GROUP_ID, GROUP, FILE, DESCRIPTION,
        expected_counts=EXPECTED_COUNTS, offsets={})

    data = base.read_target(target_path, report)
    if data is None:
        return False, report

    st = analyze(data)
    vc2_to_patch = st["raw_vc2"] + st["stale_vc2"]
    summary = {
        "free_tier": len(st["raw_free_tier"]) + len(st["pat_free_tier"]),
        "manager": len(st["raw_mgr"]) + len(st["pat_mgr"]),
        "voice_relay": len(st["raw_vrel"]) + len(st["pat_vrel"]),
        "voice_allowed": len(st["raw_vall"]) + len(st["pat_vall"]),
        "voice_cfg_s1": len(st["raw_vc1"]) + len(st["pat_vc1"]),
        "voice_cfg_s2": len(vc2_to_patch) + len(st["pat_vc2"]),
    }
    report["observed_counts"] = {
        "free_tier": {"raw": len(st["raw_free_tier"]), "patched": len(st["pat_free_tier"])},
        "manager": {"raw": len(st["raw_mgr"]), "patched": len(st["pat_mgr"])},
        "voice_relay": {"raw": len(st["raw_vrel"]), "patched": len(st["pat_vrel"])},
        "voice_allowed": {"raw": len(st["raw_vall"]), "patched": len(st["pat_vall"])},
        "voice_cfg_s1": {"raw": len(st["raw_vc1"]), "patched": len(st["pat_vc1"])},
        "voice_cfg_s2": {"raw": len(vc2_to_patch), "patched": len(st["pat_vc2"])},
    }
    report["offsets"] = {
        "free_tier_raw": hex_list(st["raw_free_tier"]),
        "free_tier_patched": hex_list(st["pat_free_tier"]),
        "manager_raw": hex_list(st["raw_mgr"]),
        "manager_patched": hex_list(st["pat_mgr"]),
        "voice_relay_raw": hex_list(st["raw_vrel"]),
        "voice_relay_patched": hex_list(st["pat_vrel"]),
        "voice_allowed_raw": hex_list(st["raw_vall"]),
        "voice_allowed_patched": hex_list(st["pat_vall"]),
        "voice_cfg_s1_raw": hex_list(st["raw_vc1"]),
        "voice_cfg_s1_patched": hex_list(st["pat_vc1"]),
        "voice_cfg_s2_raw": hex_list(vc2_to_patch),
        "voice_cfg_s2_patched": hex_list(st["pat_vc2"]),
        "voice_cfg_s2_target": hex(st["vc2_target"]) if st["vc2_target"] is not None else None,
    }

    if st["vc2_target"] is None:
        msg = "failed to resolve %s in pclntab" % sig.VOICE_CFG_S2_TARGET_FUNC
        if not base.run_missing(report, allow_missing, TAG, log, msg):
            return False, report

    for shape in ("free_tier", "manager", "voice_relay", "voice_allowed", "voice_cfg_s1", "voice_cfg_s2"):
        total = summary[shape]
        exp = EXPECTED_COUNTS[shape]
        if total == 0:
            msg = "missing %s gate signature (expected %d)" % (shape, exp)
            if not base.run_missing(report, allow_missing, TAG, log, msg):
                return False, report
        elif total != exp:
            report["messages"].append(
                "unexpected %s gate count %d (expected %d)" % (shape, total, exp)
            )
            log("[patch_gates] ERROR: %s" % report["messages"][-1])
            return False, report

    if verify:
        ok = (
            len(st["raw_free_tier"]) == 0
            and len(st["pat_free_tier"]) == EXPECTED_COUNTS["free_tier"]
            and len(st["raw_mgr"]) == 0
            and len(st["pat_mgr"]) == EXPECTED_COUNTS["manager"]
            and len(st["raw_vrel"]) == 0
            and len(st["pat_vrel"]) == EXPECTED_COUNTS["voice_relay"]
            and len(st["raw_vall"]) == 0
            and len(st["pat_vall"]) == EXPECTED_COUNTS["voice_allowed"]
            and len(st["raw_vc1"]) == 0
            and len(st["pat_vc1"]) == EXPECTED_COUNTS["voice_cfg_s1"]
            and len(vc2_to_patch) == 0
            and len(st["pat_vc2"]) == EXPECTED_COUNTS["voice_cfg_s2"]
        )
        return base.run_verify(report, ok, TAG, log), report

    n_changes = (
        len(st["raw_free_tier"])
        + len(st["raw_mgr_pairs"])
        + len(st["raw_vrel"])
        + len(st["raw_vall"])
        + len(st["raw_vc1"])
        + len(vc2_to_patch)
    )
    if n_changes == 0:
        return base.run_already(
            report, TAG, log,
            message="already patched, nothing to do",
            log_message="already patched",
            detail=" (free_tier=%d, manager=%d, vrel=%d, vall=%d, vc1=%d, vc2=%d)" %
            (len(st["pat_free_tier"]), len(st["pat_mgr"]), len(st["pat_vrel"]), len(st["pat_vall"]),
             len(st["pat_vc1"]), len(st["pat_vc2"]))), report

    for off in st["raw_free_tier"]:
        data[off:off + len(sig.RET_NIL)] = sig.RET_NIL
    for off, repl in st["raw_mgr_pairs"]:
        data[off:off + len(repl)] = repl
    for off in st["raw_vrel"]:
        data[off:off + len(sig.RET_TRUE)] = sig.RET_TRUE
    for off in st["raw_vall"]:
        data[off:off + len(sig.RET_TRUE)] = sig.RET_TRUE
    for off in st["raw_vc1"]:
        data[off:off + len(sig.REPL_VOICE_CFG_S1)] = sig.REPL_VOICE_CFG_S1
    for off in vc2_to_patch:
        repl_vc2 = sig.build_voice_cfg_s2_repl(off, st["vc2_target"])
        data[off:off + len(repl_vc2)] = repl_vc2

    report["state"] = "dry-run" if dry_run else "patched"
    report["changed"] = n_changes
    report["messages"].append("would patch" if dry_run else "patched")
    if dry_run:
        log("[patch_gates] dry-run: %d site(s) would be patched" % n_changes)
        return True, report

    base.commit_write(
        target_path, data, log, TAG,
        "patched free_tier=%d manager=%d vrel=%d vall=%d vc1=%d vc2=%d" % (
            len(st["raw_free_tier"]), len(st["raw_mgr_pairs"]), len(st["raw_vrel"]),
            len(st["raw_vall"]), len(st["raw_vc1"]), len(vc2_to_patch)))
    return True, report


if __name__ == "__main__":
    sys.exit(_cli.main(run))
