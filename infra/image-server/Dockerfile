# Self-hosted image service in fixture mode: deterministic stripe PNGs, standard library only, so a dev
# machine can run an `image.gen` step without a GPU. Flux mode (FLUX.1-schnell, Apache-2.0) runs on a GPU
# host through colab.ipynb and is not built here.
FROM python:3.12-slim

ENV PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1

WORKDIR /app
COPY requirements-fixture.txt .
RUN pip install -r requirements-fixture.txt

COPY server.py flux_engine.py ./

RUN useradd --system --uid 10001 --no-create-home imageserver
USER imageserver

ENV IMAGE_SERVER_MODE=fixture \
    IMAGE_SERVER_PORT=8000
EXPOSE 8000
HEALTHCHECK --interval=15s --timeout=5s --start-period=10s --retries=5 \
    CMD python -c "import os, urllib.request; urllib.request.urlopen('http://127.0.0.1:%s/health' % os.environ['IMAGE_SERVER_PORT'], timeout=4)"
CMD ["python", "server.py"]
