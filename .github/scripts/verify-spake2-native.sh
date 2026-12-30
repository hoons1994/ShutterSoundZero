#!/usr/bin/env bash
set -euo pipefail

# Compile the actual production Java/JNI/C sources with test-only entropy controls.
# This library is separate from the APK and tests the Linux getrandom path as well.
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)"
OUT="$ROOT/build/native-spake2-linux"
CPP="$ROOT/app/src/main/cpp"
TESTS="$ROOT/app/src/nativeTest"
: "${JAVA_HOME:?JDK 17 is required}"
ANNOTATIONS="$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1/androidx.annotation/annotation-jvm" -name '*.jar' -print -quit)"
test -s "$ANNOTATIONS"
jni_platform=linux
library=libspake2.so
c_flags=()
libs=()
if [[ -f "$JAVA_HOME/include/win32/jni_md.h" ]]; then
  # Git Bash with MinGW uses the same host-only endian shim as the Windows runner.
  OUT="$ROOT/build/native-spake2-mingw"
  jni_platform=win32
  library=spake2.dll
  c_flags=(-D__linux__=1 -I "$TESTS/include")
  libs=(-lbcrypt)
fi
mkdir -p "$OUT"
g++ -std=c++17 -I "$JAVA_HOME/include" -I "$JAVA_HOME/include/$jni_platform" \
  -I "$CPP/spake2-c/include" "$TESTS/spake2_jni_allocation_test.cpp" \
  -o "$OUT/jni-allocation-test"
"$OUT/jni-allocation-test"
for source in sha512 spake2 secure_random; do
  gcc "${c_flags[@]}" -fPIC -DSPAKE2_RANDOM_TESTING -I "$CPP/spake2-c/include" \
    -c "$CPP/spake2-c/$source.c" -o "$OUT/$source.o"
done
gcc "${c_flags[@]}" -Dmalloc=spake2_test_malloc -Dfree=spake2_test_free -I "$CPP/spake2-c/include" \
  -c "$CPP/spake2-c/spake2.c" -o "$OUT/spake2-allocation.o"
gcc -I "$CPP/spake2-c/include" "$TESTS/spake2_context_allocation_test.c" \
  "$OUT/spake2-allocation.o" "$OUT/sha512.o" "$OUT/secure_random.o" "${libs[@]}" -o "$OUT/context-allocation-test"
"$OUT/context-allocation-test"
g++ -std=c++17 -shared -fPIC -DSPAKE2_RANDOM_TESTING \
  -I "$JAVA_HOME/include" -I "$JAVA_HOME/include/$jni_platform" -I "$CPP/spake2-c/include" \
  "$CPP/spake2_jni.cpp" "$TESTS/spake2_random_test.cpp" \
  "$OUT/sha512.o" "$OUT/spake2.o" "$OUT/secure_random.o" "${libs[@]}" -o "$OUT/$library"
"$JAVA_HOME/bin/javac" -cp "$ANNOTATIONS" -d "$OUT" \
  "$ROOT/app/src/main/java/io/github/muntashirakon/crypto/spake2/Spake2Context.java" \
  "$ROOT/app/src/main/java/io/github/muntashirakon/crypto/spake2/Spake2Role.java" \
  "$TESTS/java/Spake2NativeRegression.java"
"$JAVA_HOME/bin/java" "-Djava.library.path=$OUT" -cp "$OUT" Spake2NativeRegression
