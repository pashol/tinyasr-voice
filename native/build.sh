#!/usr/bin/env bash
# Builds the TinyASR engine and the JNI bridge into one library (arm64 only).
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
engine="$root/third_party/tinyasr"
commit=c2e03f26442ab2e4b9e14c3919a85eede2f86d84
sdk="${ANDROID_HOME:-$HOME/Android/Sdk}"
bin="$sdk/ndk/28.2.13676358/toolchains/llvm/prebuilt/linux-x86_64/bin"
cc="$bin/aarch64-linux-android26-clang"

if [ ! -d "$engine" ]; then
  git clone -q --filter=blob:none --sparse https://github.com/dkaraush/tinyasr "$engine"
  git -C "$engine" sparse-checkout set src include
  git -C "$engine" checkout -q "$commit"
fi

CARGO_TARGET_DIR="$root/build/rust" CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$cc" \
  cargo build --quiet --release --features c-api --target aarch64-linux-android \
  --manifest-path "$engine/Cargo.toml"

out="$root/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$out"
"$cc" -shared -fPIC -O2 -Wall -Werror -I"$engine/include" "$root/native/jni.c" \
  "$root/build/rust/aarch64-linux-android/release/libtinyasr.a" -lm -ldl -llog \
  -Wl,-z,max-page-size=16384 -o "$out/libvoice.so"
