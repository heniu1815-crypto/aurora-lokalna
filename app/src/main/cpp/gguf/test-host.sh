#!/usr/bin/env bash
# Linux host only. Use static, position-independent dependencies compiled from the Android build's
# pinned llama.cpp source, with GGML_OPENMP=OFF, GGML_NATIVE=OFF, and BUILD_SHARED_LIBS=OFF.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
: "${LLAMA_ROOT:?Set LLAMA_ROOT to the checked-out pinned llama.cpp release}"
: "${LLAMA_HOST_BUILD:?Set LLAMA_HOST_BUILD to its Linux x64 build with static archives}"
: "${JAVA_HOME:?Set JAVA_HOME to a JDK 17+ installation}"
: "${GGUF_FIXTURE:?Set GGUF_FIXTURE to a local small text GGUF (validated with stories260K.gguf)}"
: "${CXX:=c++}"
w="$(mktemp -d)"
trap 'rm -rf "$w"' EXIT
a="$LLAMA_HOST_BUILD"
"$CXX" -std=c++17 -O2 -fPIC -shared -fvisibility=hidden -Wl,--exclude-libs,ALL -Wl,--no-undefined \
  -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" -I"$LLAMA_ROOT/include" -I"$LLAMA_ROOT/ggml/include" \
  "$here/aurora_gguf.cpp" -Wl,--start-group "$a/src/libllama.a" "$a/ggml/src/libggml.a" \
  "$a/ggml/src/libggml-cpu.a" "$a/ggml/src/libggml-base.a" -Wl,--end-group -pthread -ldl -lm -o "$w/libaurora_gguf_host.so"
"$JAVA_HOME/bin/javac" -d "$w" "$here/tests/LocalGgufNative.java"
"$JAVA_HOME/bin/java" -cp "$w" dev.nanochat.LocalGgufNative "$w/libaurora_gguf_host.so" "$GGUF_FIXTURE"
