FROM python:3.12-slim
RUN apt-get update && apt-get install -y --no-install-recommends ffmpeg && rm -rf /var/lib/apt/lists/*
RUN pip install --no-cache-dir sherpa-onnx==2.0.4 numpy
COPY server.py /app/server.py
CMD ["python", "-u", "/app/server.py"]
