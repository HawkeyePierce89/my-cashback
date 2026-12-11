# PaddleOCR v5 Cyrillic (mobile) through rapidocr, for tools/fixtures/generate.sh.
# Network is needed only while building this image: the models are downloaded at build time,
# and generate.sh runs the container with --network none.
FROM python:3.12.16-slim

RUN apt-get update \
    && apt-get install -y --no-install-recommends libgl1 libglib2.0-0 \
    && rm -rf /var/lib/apt/lists/*

RUN pip install --no-cache-dir \
    rapidocr==3.10.1 \
    onnxruntime==1.32.0 \
    pillow==13.0.0 \
    numpy==2.5.5 \
    opencv-python-headless==5.1.0.95 \
    PyYAML==6.0.4 \
    omegaconf==2.4.0 \
    pyclipper==1.4.0 \
    shapely==2.2.0

COPY paddle_ocr.py /app/paddle_ocr.py

# Download the detection, classification and Cyrillic PP-OCRv5 mobile recognition models now.
RUN python /app/paddle_ocr.py --warmup

ENTRYPOINT ["python", "/app/paddle_ocr.py"]
