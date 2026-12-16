"""Constants for RunCommandHandler.isSandboxEnabled Android bypass."""

KNOWN_FUNC = "runtime.memmove"
TARGET_FUNC = "google3/third_party/jetski/cortex/handlers/handlers.(*RunCommandHandler).isSandboxEnabled"

# Expected leaf prologue: ldr x1, [x0]
EXPECTED_PROLOGUE_FIRST = bytes.fromhex("010040f9")

# Replacement: mov x0, xzr ; ret
RET_FALSE = bytes.fromhex("e0031faac0035fd6")
