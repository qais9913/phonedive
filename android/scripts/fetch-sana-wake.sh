#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
assets=app/src/main/assets/sana-wake
aar=app/libs/sherpa-sana.aar
mkdir -p "$assets" app/libs
verify() { printf '%s  %s\n' "$1" "$2" | sha256sum -c --status; }
if ! verify b22c3fc1b6a45666d28892bb2f7694beeb77a8362d7ebd77c1a5431ec9435471 "$aar" 2>/dev/null; then
  curl --fail --location --retry 2 -o "$aar.tmp" https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8/sherpa-onnx-static-link-onnxruntime-1.13.8.aar
  verify b22c3fc1b6a45666d28892bb2f7694beeb77a8362d7ebd77c1a5431ec9435471 "$aar.tmp"; mv "$aar.tmp" "$aar"
fi
if ! verify d24fb083ae3b1041fc24e97971d60e280c9342201fbb67b0ab428a8b4a51a434 "$assets/tiny-encoder.int8.onnx" 2>/dev/null || ! verify d2fece8dd42771f1df975c6c0445770d0c292bf7547c2cae04a6c0cc57540925 "$assets/tiny-decoder.int8.onnx" 2>/dev/null || ! verify b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126 "$assets/tiny-tokens.txt" 2>/dev/null; then
  tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
  curl --fail --location --retry 2 -o "$tmp/model.tar.bz2" https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-tiny.tar.bz2
  verify c46116994e539aa165266d96b325252728429c12535eb9d8b6a2b10f129e66b1 "$tmp/model.tar.bz2"
  tar xjf "$tmp/model.tar.bz2" -C "$tmp" sherpa-onnx-whisper-tiny/{tiny-encoder.int8.onnx,tiny-decoder.int8.onnx,tiny-tokens.txt}
  dir="$tmp/sherpa-onnx-whisper-tiny"
  verify d24fb083ae3b1041fc24e97971d60e280c9342201fbb67b0ab428a8b4a51a434 "$dir/tiny-encoder.int8.onnx"
  verify d2fece8dd42771f1df975c6c0445770d0c292bf7547c2cae04a6c0cc57540925 "$dir/tiny-decoder.int8.onnx"
  verify b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126 "$dir/tiny-tokens.txt"
  cp "$dir/"* "$assets/"
fi
