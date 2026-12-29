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
tar -xjf "$work/model.tar.bz2" -C "$work" "$model/tokens.txt" "$model/README.md" "$model/bpe.model" \
    "$model/encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx" \
    "$model/decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx" \
    "$model/joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
for part in encoder decoder joiner; do
    cp "$work/$model/$part-epoch-12-avg-2-chunk-16-left-64.int8.onnx" "$out/assets/wake/$part.onnx"
done
cp "$work/$model/tokens.txt" "$out/assets/wake/"
cp "$work/$model/README.md" "$out/assets/licenses/gigaspeech-model.md"
curl -fsSL --retry 3 https://raw.githubusercontent.com/k2-fsa/sherpa-onnx/v2.0.4/LICENSE -o "$out/assets/licenses/sherpa-onnx-Apache-2.0.txt"
for notice in LICENSE ThirdPartyNotices.txt; do
    curl -fsSL --retry 3 "https://raw.githubusercontent.com/microsoft/onnxruntime/v1.28.2/$notice" -o "$out/assets/licenses/onnxruntime-$notice"
done

# Synthetic speech for the instrumentation APK only. Use different speakers from the
# Piper LibriTTS-R model (dataset: https://www.openslr.org/141/, CC BY 4.0).
voice=https://huggingface.co/rhasspy/piper-voices/resolve/main/en/en_US/libritts_r/medium/en_US-libritts_r-medium.onnx
curl -fsSL --retry 3 "$voice" -o "$work/test-voice.onnx"
curl -fsSL --retry 3 "$voice.json" -o "$work/test-voice.onnx.json"
sha256sum -c <<CHECKSUM
10bb85e071d616fcf4071f369f1799d0491492ab3c5d552ec19fb548fac13195  $work/test-voice.onnx
b471dc60d2d8335e819c393d196d6fbf792817f40051257b269878505bc9afb3  $work/test-voice.onnx.json
CHECKSUM
python3 -m venv "$work/venv"
"$work/venv/bin/pip" install --quiet --only-binary=:all: piper-tts==1.9.3 sentencepiece==0.2.1 numpy
"$work/venv/bin/python" -u .github/scripts/wake-samples.py "$work" "$model" "$out"

# A disposable test pattern with a silent AAC track for MP4 trim/mute checks.
"$work/venv/bin/pip" install --quiet --only-binary=:all: imageio-ffmpeg==0.6.0
ffmpeg=$("$work/venv/bin/python" -c 'import imageio_ffmpeg; print(imageio_ffmpeg.get_ffmpeg_exe())')
"$ffmpeg" -nostdin -loglevel error -f lavfi -i testsrc2=size=320x240:rate=24 \
    -f lavfi -i anullsrc=r=44100:cl=mono -t 3 -c:v libx264 -pix_fmt yuv420p -preset ultrafast \
    -g 12 -c:a aac -movflags +faststart -y "$out/test-assets/edit-test.mp4"
