"""Disable Linux desktop command sandbox in RunCommandHandler.isSandboxEnabled.

On Android, language_server runs through the bundled glibc loader (libloader.so),
so /proc/self/exe resolves to libloader.so and desktop CLONE_NEWUSER / seccomp-unotify
sandbox re-exec fails even on custom Android kernels where CONFIG_USER_NS=y.
Patching RunCommandHandler.isSandboxEnabled to `mov x0, xzr; ret` unconditionally
returns false on Android while leaving the Android app sandbox intact.
"""

import sys

from patch_lib import cli as _cli
from patch_lib import module_base as mb
from groups.sandbox import analyze as _analyze, signatures as sig

GROUP_ID = "sandbox"
GROUP = "sandbox"
FILE = "sandbox"
DESCRIPTION = "Force RunCommandHandler.isSandboxEnabled() -> false on Android."
TAG = "patch_sandbox"


def run(target_path, verify=False, dry_run=False, allow_missing=False, log=print):
    report = mb.new_report(
        GROUP_ID,
        GROUP,
        FILE,
        DESCRIPTION,
        expected_counts={"is_sandbox_enabled": 1},
        observed_counts={},
        offsets={},
    )

    data = mb.read_target(target_path, report)
    if data is None:
        return False, report

    res = _analyze.analyze(data)
    if "error" in res:
        if res.get("missing"):
            return mb.run_missing(report, allow_missing, TAG, log, res["error"]), report
        report["state"] = "error"
        report["messages"].append(res["error"])
        log("[%s] ERROR: %s" % (TAG, res["error"]))
        return False, report

    raw_sites = res["raw"]
    pat_sites = res["patched"]
    report["observed_counts"] = {
        "raw": len(raw_sites),
        "patched": len(pat_sites),
    }
    report["offsets"] = {
        "function": hex(res["fn_entry"]),
        "raw": [hex(off) for off, _ in raw_sites],
        "patched": [hex(off) for off, _ in pat_sites],
    }

    if verify:
        ok = len(raw_sites) == 0 and len(pat_sites) == 1
        return mb.run_verify(report, ok, TAG, log), report

    if len(pat_sites) == 1:
        return mb.run_already(
            report,
            TAG,
            log,
            message="already patched (%s @%s)" % (sig.TARGET_FUNC, hex(pat_sites[0][0])),
        ), report

    file_off, pat_bytes = raw_sites[0]
    if dry_run:
        report["state"] = "dry-run"
        report["changed"] = 0
        report["would_change"] = 1
        msg = "would patch %s @%s" % (sig.TARGET_FUNC, hex(file_off))
        report["messages"].append(msg)
        log("[%s] %s" % (TAG, msg))
        return True, report

    data[file_off:file_off + len(pat_bytes)] = pat_bytes
    report["state"] = "patched"
    report["changed"] = 1
    msg = "patched %s @%s" % (sig.TARGET_FUNC, hex(file_off))
    report["messages"].append(msg)
    mb.commit_write(target_path, data, log, TAG, msg)
    return True, report


if __name__ == "__main__":
    sys.exit(_cli.main(run, as_json=True))
