#!/usr/bin/env bash
set -e
mkdir -p app/src/main/assets/models

echo "Place open-source ONNX models in app/src/main/assets/models/:"
echo "  1) modnet_hair.onnx             (MODNet Portrait Matting ONNX, 512x512 input)"
echo "  2) depth_anything_v2_small.onnx (Depth Anything V2 Small ONNX, 384x384 input)"
echo ""
echo "Note: Even without .onnx files, the app runs out-of-the-box using its built-in guided matting & depth engine."
