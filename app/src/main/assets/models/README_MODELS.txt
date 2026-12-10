Optional Neural ONNX Weights Directory (app/src/main/assets/models/):

1. modnet_hair.onnx
   - MODNet photographic portrait matting exported to ONNX (1x3x512x512 input, 1x1x512x512 alpha output).
2. depth_anything_v2_small.onnx
   - Depth Anything V2 Small exported to ONNX (1x3x384x384 input, depth output).

If these files are absent, OpenSourceDepthMattingEngine automatically runs its built-in multi-stage salience + depth + guided hair-strand matting + color decontamination engine with zero errors.
