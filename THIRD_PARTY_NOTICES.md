# Third-party notices

The Android app bundles the on-device OCR components below. The full licence texts ship inside
the APK as the asset `licenses/third_party_notices.txt`
([`androidApp/src/main/assets/licenses/third_party_notices.txt`](androidApp/src/main/assets/licenses/third_party_notices.txt)).
The iOS app uses only Apple system frameworks (Vision, PhotosUI, ImageIO, CoreGraphics) for OCR.

| Component | Files in the APK | Licence | Attribution |
|---|---|---|---|
| PaddleOCR models: PP-OCRv6 text detection (small) and PP-OCRv5 Cyrillic text recognition (mobile) | `assets/ocr/PP-OCRv6_det_small.onnx`, `assets/ocr/cyrillic_PP-OCRv5_rec_mobile.onnx` | Apache-2.0 | Copyright (c) 2016 PaddlePaddle Authors. https://github.com/PaddlePaddle/PaddleOCR |
| RapidOCR ONNX conversion of those models | the same two files | Apache-2.0 | Copyright (c) 2021 RapidAI. https://github.com/RapidAI/RapidOCR |
| ONNX Runtime 1.28.0 (`com.microsoft.onnxruntime:onnxruntime-android`) | `lib/*/libonnxruntime.so`, `lib/*/libonnxruntime4j_jni.so`, `ai.onnxruntime` classes | MIT | Copyright (c) Microsoft Corporation. https://github.com/microsoft/onnxruntime |

The model files are the RapidOCR conversions as published (pinned by SHA-256 in
[`androidApp/ocr-models.lock`](androidApp/ocr-models.lock)); this project does not modify them.
ONNX Runtime itself incorporates third-party components; their notices (ONNX Runtime's
`ThirdPartyNotices.txt` for v1.28.0) are reproduced at the end of the asset.
