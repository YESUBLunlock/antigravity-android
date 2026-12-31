#!/usr/bin/env bash
set -euo pipefail

export PREFIX="${PREFIX:-$HOME/usr}"
export TMPDIR="$PREFIX/tmp"
export PATH="$PREFIX/lib/jvm/java-17-openjdk/bin:$PREFIX/bin:$HOME/runtime/bin:$HOME/.local/bin:$PATH"
mkdir -p "$TMPDIR"

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"

ANDROID_JSON_JAR="${ANDROID_JSON_JAR:-}"
if [ -z "$ANDROID_JSON_JAR" ]; then
    for candidate in \
        "$HOME/.gemini/antigravity-app/brain/5763df6a-edd3-431e-b023-3761dd499fae/scratch/android-json.jar" \
        "$HOME/.gemini/antigravity-app/brain"/*/scratch/android-json.jar; do
        if [ -f "$candidate" ]; then
            ANDROID_JSON_JAR="$candidate"
            break
        fi
    done
fi

if [ -z "$ANDROID_JSON_JAR" ] || [ ! -f "$ANDROID_JSON_JAR" ]; then
    echo "ERROR: android-json.jar not found. Set ANDROID_JSON_JAR=/path/to/android-json.jar" >&2
    exit 1
fi

WORK="$TMPDIR/agy-gpt-tools-test"
rm -rf "$WORK"
mkdir -p "$WORK/gen/com/agy" "$WORK/stubs/android/util" "$WORK/classes" "$WORK/testclasses"

cat >"$WORK/gen/com/agy/BuildConfig.java" <<'EOF'
package com.agy;
public final class BuildConfig {
    private BuildConfig() {}
    public static final int PORT = 45157;
    public static final int PORT_DEV = 45158;
    public static final String CORE_VERSION = "2.43.10";
    public static final String OAUTH_SCHEME = "antigravity";
    public static final String APP_NAME = "Antigravity";
    public static final int MIN_API = 24;
    public static final boolean REGION_BYPASS = false;
}
EOF

cat >"$WORK/stubs/android/util/Base64.java" <<'EOF'
package android.util;
public class Base64 {
    public static final int URL_SAFE = 8, NO_WRAP = 2, NO_PADDING = 1, DEFAULT = 0;
    public static byte[] decode(String s, int f) {
        return ((f & 8) != 0 ? java.util.Base64.getUrlDecoder() : java.util.Base64.getDecoder()).decode(s);
    }
    public static String encodeToString(byte[] b, int f) {
        java.util.Base64.Encoder e = (f & 8) != 0 ? java.util.Base64.getUrlEncoder() : java.util.Base64.getEncoder();
        return ((f & 1) != 0 ? e.withoutPadding() : e).encodeToString(b);
    }
}
EOF

cat >"$WORK/stubs/android/util/Log.java" <<'EOF'
package android.util;
public class Log {
    public static int d(String t, String m) { return 0; }
    public static int i(String t, String m) { return 0; }
    public static int w(String t, String m) { return 0; }
    public static int w(String t, String m, Throwable tr) { return 0; }
    public static int e(String t, String m) { return 0; }
    public static int e(String t, String m, Throwable tr) { return 0; }
}
EOF

cd "$REPO_ROOT"
javac -encoding UTF-8 --release 11 -cp tools/android.jar -d "$WORK/classes" \
    $(find app/src/main/java "$WORK/gen" -name '*.java')
javac -encoding UTF-8 --release 11 -cp "$WORK/classes:$ANDROID_JSON_JAR:tools/android.jar" -d "$WORK/testclasses" \
    "$WORK/stubs/android/util/Base64.java" \
    "$WORK/stubs/android/util/Log.java" \
    "$SCRIPT_DIR/GptToolImageCompatTest.java"

timeout 20s java -ea -cp "$WORK/testclasses:$WORK/classes:$ANDROID_JSON_JAR:tools/android.jar" \
    com.agy.core.GptToolImageCompatTest
