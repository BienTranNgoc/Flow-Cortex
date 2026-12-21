# Self-hosted Vietnamese TTS (VieNeu-TTS v3 Turbo: Apache-2.0 weights, ONNX, preset voices).
# The model is downloaded at build time so the container runs with no network (HF_HUB_OFFLINE=1).
FROM python:3.12-slim

ENV PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1 \
    HF_HOME=/opt/hf-cache

WORKDIR /app
# requirements.txt is the full hash-pinned lock of requirements.in (see the header there): no dependency,
# direct or transitive, can change between two builds. Wheels only: no package runs a setup script at install
# (every pin has a manylinux wheel for Python 3.12, checked with `uv pip compile --only-binary :all:`).
COPY requirements.txt .
RUN pip install --require-hashes --no-deps --only-binary :all: -r requirements.txt

# One synthesis at build time: downloads pnnbao-ump/VieNeu-TTS-v3-Turbo into HF_HOME and proves the
# pinned set works (an unpinned tokenizers 1.x crashes here), so a broken image never ships.
RUN python -c "from vieneu import Vieneu; t = Vieneu(); a = t.infer('Xin chào', voice='Hải Đăng'); assert a.size > 0"

COPY server.py .

RUN useradd --system --uid 10001 --no-create-home tts && chown -R tts /opt/hf-cache
USER tts

ENV HF_HUB_OFFLINE=1 \
    TTS_PORT=8000
EXPOSE 8000
HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=5 \
    CMD python -c "import os, urllib.request; urllib.request.urlopen('http://127.0.0.1:%s/health' % os.environ['TTS_PORT'], timeout=4)"
CMD ["python", "server.py"]
