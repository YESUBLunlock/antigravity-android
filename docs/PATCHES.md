# AArch64 Binary Patching Pipeline (`patches/`)

This document details the low-level AOT (Ahead-of-Time) binary patch pipeline used in **Antigravity for Android** to adapt the official Google `language_server` (64-bit ELF AArch64) to the Android Linux runtime.

---

## 1. Principles & Design Constraints

1. **No Fixed Offsets:** The pipeline never hardcodes byte offsets. Patch locations are discovered dynamically via instruction signatures, regex patterns, or by parsing the Go `pclntab`.
2. **Fail-Closed Verification:** If any signature count deviates from expectations (`expected_counts`), patching terminates immediately without saving to disk.
3. **Idempotent:** Re-running the pipeline on an already-patched binary verifies the applied signatures and exits cleanly with status `already`.
4. **Staging Isolation:** The pristine archive binary (`core/language_server`) is never touched; all operations run against `build/staging/language_server`.

---

## 2. Patch Groups

```
patches/
├── groups/
│   ├── syscalls/      # Android Seccomp Bypass (faccessat2, fchmodat2, pidfd_open, copy_file_range)
│   ├── userns/        # Android Kernel CONFIG_USER_NS=n Capability Detection (exebox.userNamespacesBlocked)
│   ├── sandbox/       # Disable Desktop Sandbox (RunCommandHandler.isSandboxEnabled -> false)
│   ├── resolv/        # Length-preserving DNS Resolver Rewrite
│   ├── sigill/        # Preserve LD_PRELOAD SIGILL Handler (ARMv8.0-A)
│   ├── failfast/      # ARMv8.0-A .preinit_array CPU Check & Atomic Bypass
│   ├── gates/         # Optional (--region-bypass) Eligibility & Voice Gates
│   └── auth/          # Legacy OAuth Deep Link Rewrite (inactive in GROUP_MODULES)
```

### A. Android Seccomp Bypass (`groups/syscalls`)
- **Problem:** Modern Linux kernels (4.5–5.8+) added `copy_file_range` (285), `pidfd_open` (434), `faccessat2` (439), and `fchmodat2` (452). On Android (especially Android 7–10 / kernels `< 5.3`), Android's seccomp-BPF filter intercepts these syscalls with `SECCOMP_RET_TRAP`, killing the process with `SIGSYS` before Go's runtime fallback (`kill`/`/proc/<pid>` or `read`/`write`) can run.
- **Solution:** Rather than blind byte replacement across the ~223 MB binary, the module parses the Go runtime `pclntab` and resolves the exact `runtime.text` (`textStart`) via ELF `.rela.dyn` (`moduledata`):
  1. Validates `pclntab` by locating `runtime.memmove`.
  2. Resolves exact function boundaries and retargets syscall numbers inside function bodies:
     - `syscall.faccessat2` & `x/sys/unix.Faccessat2`: `MOVZ X0/X1, #439` $\longrightarrow$ `#48` (`faccessat`).
     - `syscall.fchmodat2`: `MOVZ X0, #452` $\longrightarrow$ `#53` (`fchmodat`).
  3. Replaces Android 7–10 seccomp-trapped probe syscalls with clean in-place `ENOSYS` (`38`) returns so Go automatically uses its POSIX fallback paths without ever executing the blocked syscall:
     - `internal/syscall/unix.PidFDOpen` & `x/sys/unix.PidfdOpen` (`434`, `pidfd_open`) $\longrightarrow$ `(-1, syscall.ENOSYS)`.
     - `internal/syscall/unix.CopyFileRange` (`285`, `copy_file_range`) $\longrightarrow$ `(0, syscall.ENOSYS)`.

### A2. Android Kernel `CONFIG_USER_NS=n` Detection (`groups/userns`)
- **Problem:** Upstream `exebox.userNamespacesBlocked` checks whether `/proc/sys/user/max_user_namespaces` equals `"0"`, but ignores `ENOENT` when the sysctl does not exist at all. Because Android GKI kernels compile out Linux user namespaces (`CONFIG_USER_NS=n`), `/proc/sys/user/max_user_namespaces` is absent, causing `exebox.Availability()` to falsely report `sandboxAvailable = true`, auto-enrolling users in sandboxed modes (`maybeEnrollNewUserInAutoMode`), and failing every `run_command` with `fork/exec .../libloader.so: invalid argument` (`EINVAL` on `CLONE_NEWUSER`).
- **Solution:** Resolves `google3/devtools/ai/sandbox/exebox.userNamespacesBlocked` via Go `pclntab` and redirects the `err != nil` branch of the `/proc/sys/user/max_user_namespaces` read (`len == 34`) directly to the function's `"user namespaces are disabled"` return block (`sandboxAvailable = false`), while preserving normal sysctl evaluation on kernels where `CONFIG_USER_NS=y`.

### A3. Android Desktop Sandbox Disable (`groups/sandbox`)
- **Problem:** Even on custom Android kernels compiled with `CONFIG_USER_NS=y`, `language_server` runs via `libloader.so` (`ld-linux-aarch64.so.1`), so `/proc/self/exe` resolves to `libloader.so` and desktop `CLONE_NEWUSER` / `seccomp-unotify` re-exec fails on `run_command`.
- **Solution:** Resolves `(*RunCommandHandler).isSandboxEnabled` via Go `pclntab` and patches its prologue to `mov x0, xzr ; ret` (`false`) in both standard and `--region-bypass` builds.

### B. DNS Resolver Rewrite (`groups/resolv`)
- **Problem:** When running with `GODEBUG=netdns=go`, the Go resolver attempts to open `/etc/resolv.conf`, which does not exist on Android.
- **Solution:** Exactly 16-byte length-preserving string rewrite:
  - Raw: `/etc/resolv.conf` (16 bytes)
  - Patch: `etc//resolv.conf` (16 bytes)
  - The leading `/` is removed, making the path relative. Because `CoreLauncher.java` sets the process working directory to `<filesDir>`, the core resolves `<filesDir>/etc/resolv.conf` dynamically generated by `NetworkConfigWriter.java`.

### C. ARMv8.0-A SIGILL Preservation (`groups/sigill`) & Preinit Compatibility (`groups/failfast`)
- **`groups/sigill`:** Protects `LD_PRELOAD` `liblse_compat.so`'s `SIGILL` trap-and-emulate handler across the entire process lifetime on ARMv8.0-A CPUs (e.g. Snapdragon 680/685 `bengal`):
  1. `runtime.rt_sigaction`: skips Go's registration for `SIGILL` (signal 4) so Go never replaces `liblse_compat.so`'s handler.
  2. `runtime.setsig`: patches `sa.sa_mask` from `mov x3, #-1` (`~0ULL`) to `mov x3, #-9` (`~(1ULL << 3)`) so Go signal handlers (`SIGURG` async preemption, `SIGCHLD`, `SIGPROF`) never mask `SIGILL` while executing (Linux `force_sig_info_to_task` resets a masked synchronous `SIGILL` to `SIG_DFL` and kills the process with exit code `132`).
  3. `runtime.rtsigprocmask`: strips the `SIGILL` bit (`0x8`) from `newset` on `SIG_BLOCK`/`SIG_SETMASK` using a stack copy at `[sp, #8]` (safe for read-only `.rodata` `sigset_all`).
  Paired with pure ARMv8.0-A `liblse_compat.so` (`SA_ONSTACK`, `sigprocmask`/`pthread_sigmask` `SIGILL` unmask hooks, and software IEEE-754 FP16 emulation with zero `FEAT_FP16`/LSE instructions).
- **`groups/failfast`:** Dynamically inspects `.preinit_array` entries to bypass preinit CPU capability fail-fast traps and replace the preinit LSE atomic with an ARMv8.0-A-safe sequence.

### D. Optional Eligibility & Voice Gates (`groups/gates`)
- **Activation:** Skipped in standard releases (`--skip-gates` in `02-patch.sh`); enabled only when building with `bash build.sh --region-bypass`.
- **Coverage:**
  1. **Free-Tier Eligibility Gate (1 site):** Located dynamically via Go `pclntab` at `authclient.checkFreeTierEligibility` $\to$ `mov x0, xzr ; ret` (`e0 03 1f aa c0 03 5f d6`), returning `nil` `*ValidationResult` (eligible).
  2. **Manager / PersonalAuthValidator Gate (1 site):** Located dynamically via Go `pclntab` inside `authclient.(*PersonalAuthValidator).Validate` (register-agnostic across `x0/w3` and `x3/w4`): `ldrb w<rval>, [x<rbase>, #8]` + `tbz w<rval>, #0` $\to$ `mov w<rval>, #1 ; strb w<rval>, [x<rbase>, #8]`.
  3. **Voice Gates & Config:** `(*Server).isVoiceRelayEnabled` & `(*Server).isVoiceAllowedIn` (resolved via Go `pclntab` $\to$ `orr x0, xzr, #1 ; ret`), plus `ResolveRequestAgentConfig` Sites 1 & 2 with dynamic `BL buildProductAPICustomAgentSpec` resolution.
- **Safety Invariant:** Eligibility and voice entry patches are scoped strictly via Go `pclntab`; unscoped byte regexes must never match gRPC `buffer.(*Unbounded).Load` or channelz structures.

### E. Legacy OAuth Deep Link Rewrite (`groups/auth`, inactive)
- Retained in `patches/groups/auth/` for reference but intentionally omitted from `GROUP_MODULES` in `patches/patch_lib/runner.py` so the browser shows the unmodified OAuth success page before handing off to Android.

---

## 3. Extending the Patch Pipeline

To add a new patch group:
1. Create `patches/groups/<name>/`:
   - `signatures.py`: Constants, opcodes, expected match counts.
   - `analyze.py`: In-memory scanner operating on `bytearray`.
   - `module.py`: Implements `run(target_path, verify, dry_run, allow_missing, log)`.
2. Register the module in `patches/patch_lib/runner.py` under `GROUP_MODULES`.
3. Add schema declarations to `patches/manifest.json`.
4. Verify with `python3 patches/patch_runner.py <staged_binary> --dry-run` and `--verify`.
