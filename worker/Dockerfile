# syntax=docker/dockerfile:1

# --- uv on the base image, with the lock in /app ----------------------------------
# Not pinned to $BUILDPLATFORM: uv installs native wheels (pydantic-core,
# rpds-py, ...) that must match the architecture the image runs on.
FROM python:3.12-slim AS uv-base
COPY --from=ghcr.io/astral-sh/uv:0.12.21 /uv /usr/local/bin/uv
ENV UV_COMPILE_BYTECODE=1 \
    UV_LINK_MODE=copy \
    UV_PYTHON_DOWNLOADS=never
WORKDIR /app
COPY pyproject.toml uv.lock .python-version ./

# --- build stage: the locked runtime dependencies + the worker, in /app/.venv ---
FROM uv-base AS build
# --no-build: dependencies come from wheels only, so no sdist setup code runs; uv
# still builds the worker itself.
RUN uv sync --frozen --no-build --no-dev --no-install-project
COPY src ./src
RUN uv sync --frozen --no-build --no-dev --no-editable

# --- media build: the same plus the `media` extra (CPU torch, faster-whisper,
# audio-separator) and the bundled models. The provider image never gets these. ---
FROM uv-base AS build-media
RUN uv sync --frozen --no-build --no-dev --no-install-project --extra media
# The running worker has no network: every model is fetched here. Sources and licences
# are listed in MODELS.md.
ENV HF_HUB_DISABLE_TELEMETRY=1
RUN /app/.venv/bin/python -c "from faster_whisper import download_model; download_model('small', output_dir='/models/faster-whisper-small')" \
 && rm -rf /root/.cache
# audio-separator refuses to start without ffmpeg, even to download.
RUN apt-get update \
 && apt-get install -y --no-install-recommends ffmpeg \
 && rm -rf /var/lib/apt/lists/* \
 && /app/.venv/bin/audio-separator --download_model_only \
      --model_filename UVR-MDX-NET-Inst_HQ_3.onnx --model_file_dir /models/audio-separator \
 && rm -rf /root/.cache
COPY MODELS.md /models/MODELS.md
COPY src ./src
RUN uv sync --frozen --no-build --no-dev --no-editable --extra media

# --- runtime stage: ffmpeg from the distro, unprivileged user -------------------
FROM python:3.12-slim AS media-runtime
# The subtitle and label fonts come from fonts-dejavu-core (Vietnamese diacritics).
RUN apt-get update \
 && apt-get install -y --no-install-recommends ffmpeg fonts-dejavu-core \
 && rm -rf /var/lib/apt/lists/* \
 && useradd --system --uid 10001 --no-create-home worker \
 && install -d -m 0700 -o worker -g worker /run/flowcortex

COPY --from=build-media /models /models
COPY --from=build-media /app/.venv /app/.venv
# librosa (used by audio-separator) compiles with numba, which caches next to the installed
# package unless pointed elsewhere; site-packages is read-only for the worker user.
ENV PATH=/app/.venv/bin:$PATH \
    PYTHONUNBUFFERED=1 \
    HF_HUB_OFFLINE=1 \
    NUMBA_CACHE_DIR=/tmp/numba-cache \
    FLOWCORTEX_WHISPER_MODEL_DIR=/models/faster-whisper-small \
    FLOWCORTEX_SEPARATOR_MODEL_DIR=/models/audio-separator
USER 10001
WORKDIR /tmp

HEALTHCHECK --interval=15s --timeout=5s --start-period=20s --retries=3 \
  CMD ["python", "-m", "flowcortex_worker.healthcheck"]

ENTRYPOINT ["python", "-m", "flowcortex_worker"]

# --- media-test: the media runtime plus pytest, for the `models` test tier. The tests are
# mounted at run time (they are not in the build context). ---
FROM build-media AS build-media-test
RUN uv sync --frozen --no-build --no-editable --extra media

FROM media-runtime AS media-test
COPY --from=build-media-test /app/.venv /app/.venv
WORKDIR /app
ENTRYPOINT ["python", "-m", "pytest", "-p", "no:cacheprovider"]

FROM python:3.12-slim AS provider-runtime
RUN apt-get update \
 && apt-get install -y --no-install-recommends ffmpeg \
 && rm -rf /var/lib/apt/lists/* \
 && useradd --system --uid 10001 --no-create-home worker \
 && install -d -m 0700 -o worker -g worker /run/flowcortex

COPY --from=build /app/.venv /app/.venv
ENV PATH=/app/.venv/bin:$PATH \
    PYTHONUNBUFFERED=1
USER 10001
WORKDIR /tmp

HEALTHCHECK --interval=15s --timeout=5s --start-period=20s --retries=3 \
  CMD ["python", "-m", "flowcortex_worker.healthcheck"]

ENTRYPOINT ["python", "-m", "flowcortex_worker.provider"]
