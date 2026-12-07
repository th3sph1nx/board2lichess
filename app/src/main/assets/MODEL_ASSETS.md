# Chess Piece Classifier Model Asset

Drop your quantized 13-class TensorFlow Lite chess piece classifier at:

`app/src/main/assets/chess_piece_classifier.tflite`

## Expected Tensor Contract
- **Input tensor (`index 0`)**:
  - Shape: `[1, H, W, 3]` (per-square) or `[64, H, W, 3]` (batched full board), e.g., `[64, 64, 64, 3]`
  - Type: `UINT8` (`0..255` RGB) or `FLOAT32` (`0.0..1.0` normalized RGB)
- **Output tensor (`index 0`)**:
  - Shape: `[1, 13]` or `[64, 13]`
  - Type: `UINT8` or `FLOAT32`
  - Class index order (must match `PieceClass.kt`):
    `0: empty`, `1: wP`, `2: wN`, `3: wB`, `4: wR`, `5: wQ`, `6: wK`,
    `7: bP`, `8: bN`, `9: bB`, `10: bR`, `11: bQ`, `12: bK`

## Generating a Model
See `ml/train_chess_cnn.py` in the repository root for a compact MobileNetV2 / depthwise-separable CNN training & INT8 quantization script that exports `chess_piece_classifier.tflite` directly into this directory.

If `chess_piece_classifier.tflite` is not present, `TflitePieceClassifier` automatically falls back to `HeuristicPieceClassifier` so the app remains functional offline without crashing.
