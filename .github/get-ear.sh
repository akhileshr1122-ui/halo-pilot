#!/bin/bash
# The speech engine (sherpa-onnx, Apache 2.0) and the English model (Kroko ASR by Banafo, see its license at huggingface.co/Banafo/Kroko-ASR).
set -e; cd "$(dirname "$0")/.."; R=https://github.com/k2-fsa/sherpa-onnx/releases/download; N=sherpa-onnx-streaming-zipformer-en-kroko-2025-08-06
mkdir -p app/libs app/src/main/assets/ear
curl -sSfL --retry 3 -o app/libs/sherpa-onnx.aar $R/v2.0.4/sherpa-onnx-2.0.4.aar
curl -sSfL --retry 3 -o /tmp/ear.tbz $R/asr-models/$N.tar.bz2; tar xjf /tmp/ear.tbz -C /tmp; for f in encoder.onnx decoder.onnx joiner.onnx tokens.txt; do cp /tmp/$N/$f app/src/main/assets/ear/; done
sha256sum -c .github/ear.sha256
