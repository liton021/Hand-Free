#!/usr/bin/env bash
set -euo pipefail

work="$RUNNER_TEMP/hand-free-wake"
out=app/voice-deps
model=sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01
base=https://github.com/k2-fsa/sherpa-onnx/releases/download
mkdir -p "$work" "$out/assets/wake" "$out/assets/licenses"
curl -fsSL --retry 3 "$base/v2.0.4/sherpa-onnx-static-link-onnxruntime-2.0.4.aar" -o "$work/runtime.aar"
curl -fsSL --retry 3 "$base/kws-models/$model.tar.bz2" -o "$work/model.tar.bz2"
sha256sum -c <<CHECKSUM
0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087  $work/runtime.aar
f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a  $work/model.tar.bz2
CHECKSUM
cp "$work/runtime.aar" "$out/sherpa-onnx.aar"
tar -xjf "$work/model.tar.bz2" -C "$work" "$model/tokens.txt" "$model/README.md" \
    "$model/encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx" \
    "$model/decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx" \
    "$model/joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
for part in encoder decoder joiner; do
    cp "$work/$model/$part-epoch-12-avg-2-chunk-16-left-64.int8.onnx" "$out/assets/wake/$part.onnx"
done
mkdir -p "$out/test-assets"
sudo apt-get update -qq
sudo apt-get install -y -qq espeak-ng
for speed in 120 145 170; do
    espeak-ng -v en-us -s "$speed" -w "$work/wake.wav" 'Hey Jarvis'
    python3 - "$work/wake.wav" "$out/test-assets/wake-$speed.pcm" <<'PY'
import array, sys, wave
with wave.open(sys.argv[1], 'rb') as clip:
    assert clip.getnchannels() == 1 and clip.getsampwidth() == 2
    ratio = clip.getframerate() / 16000
    src = array.array('h', clip.readframes(clip.getnframes()))
    dst = array.array('h', (src[int(j * ratio)] for j in range(int(len(src) / ratio))))
with open(sys.argv[2], 'wb') as pcm:
    pcm.write(bytes(16000) + dst.tobytes() + bytes(32000))
PY
done
cp "$work/$model/tokens.txt" "$out/assets/wake/"
cp "$work/$model/README.md" "$out/assets/licenses/gigaspeech-model.md"
curl -fsSL --retry 3 https://raw.githubusercontent.com/k2-fsa/sherpa-onnx/v2.0.4/LICENSE -o "$out/assets/licenses/sherpa-onnx-Apache-2.0.txt"
for notice in LICENSE ThirdPartyNotices.txt; do
    curl -fsSL --retry 3 "https://raw.githubusercontent.com/microsoft/onnxruntime/v1.28.2/$notice" -o "$out/assets/licenses/onnxruntime-$notice"
done
