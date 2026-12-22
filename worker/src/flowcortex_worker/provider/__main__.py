"""Entrypoint for the provider worker container."""

import logging
import os
import signal
import sys
import threading
import time
from collections.abc import Callable, Mapping
from concurrent.futures import ThreadPoolExecutor
from types import FrameType
from typing import Any
from urllib.parse import urlparse

import pika

from flowcortex_worker import telemetry
from flowcortex_worker.config import Settings
from flowcortex_worker.consumer import Consumer
from flowcortex_worker.contracts.media_progress import VendorTaskReport, VendorWait
from flowcortex_worker.errors import PermanentError
from flowcortex_worker.healthcheck import prepare_state_dir
from flowcortex_worker.runtime import ProcessRunner, Supervisor
from flowcortex_worker.storage import Storage, client_from, remove_leftovers

from .adapter import (
    CapabilityProviderAdapter,
    FixtureProviderAdapter,
    KeyframeAdapter,
    LipsyncAdapter,
    ScriptAdapter,
    SpeechAdapter,
    VideoAdapter,
)
from .azure_adapter import (
    PROVIDER_AZURE,
    AzureSpeechAdapter,
    FallbackSpeechAdapter,
    azure_config_from_env,
)
from .capabilities import ExecutionContext, execute
from .contracts.provider_job import ProviderJob
from .control import ControlClient, ControlConfig
from .edge_adapter import PROVIDER_EDGE, EdgeSpeechAdapter, config_from_env
from .fal_queue import probe_fal_queue, urllib_fetch
from .h3_adapter import PROVIDER_H3, H3Adapter, H3Config
from .keyframe_adapter import SeedreamConfig, SeedreamKeyframeAdapter
from .lipsync_adapter import KlingLipsyncAdapter, KlingLipsyncConfig
from .minimax_adapter import PROVIDER_MINIMAX, MinimaxAdapter, MinimaxConfig
from .openai_adapter import (
    _OPENAI_BASE_URL,
    _OPENAI_SCRIPT_MODEL,
    PROVIDER_OPENAI,
    select_adapter,
)
from .seedance_adapter import PROVIDER_SEEDANCE, SeedanceAdapter, SeedanceConfig
from .vendor_jobs import ProbeFn, ProbeRegistry
from .veo_adapter import PROVIDER_VEO, VeoAdapter, VeoConfig
from .vieneu_adapter import PROVIDER_VIENEU, VieneuSpeechAdapter
from .vieneu_adapter import config_from_env as vieneu_config_from_env
from .wan_adapter import PROVIDER_WAN, WanAdapter, WanConfig

log = logging.getLogger("flowcortex_provider_worker")

PROVIDER_FIXTURE = "fixture"
TELEMETRY_FLUSH_SECONDS = 5.0
JOB_THREAD_PREFIX = "provider-job"
# Mirrors providerJobDeliveryLimit in contracts/limits.json, the x-delivery-limit the backend
# declares on both provider job queues. Equal values put the terminal error on the broker's
# last delivery; a higher value lets the broker dead-letter first, so the backend never
# receives a result.
MAX_TRANSIENT_REDELIVERIES = 3
# Video clips run for minutes, so they have their own queue and worker pool; a clip in progress
# never holds up a script, storyboard or speech job waiting on provider.jobs.
PROVIDER_QUEUES = ("provider.jobs", "provider.video.jobs")
VIDEO_QUEUE = PROVIDER_QUEUES[1]
VIDEO_CAPABILITY = "generate_video"


def provider_queue() -> str:
    """The job queue this container consumes, from PROVIDER_QUEUE (unset: provider.jobs)."""
    queue = os.environ.get("PROVIDER_QUEUE", "").strip() or PROVIDER_QUEUES[0]
    if queue not in PROVIDER_QUEUES:
        raise RuntimeError(
            f"Unknown PROVIDER_QUEUE '{queue}'; accepted values: {', '.join(PROVIDER_QUEUES)}"
        )
    return queue


def _parallel_clips_enabled() -> bool:
    return os.environ.get("AD_VIDEO_PARALLEL_CLIPS_ENABLED", "false").strip().lower() in {
        "1",
        "true",
        "yes",
        "on",
    }


def main() -> int:
    telemetry.configure_logging()
    queue = provider_queue()
    parallel_clips_enabled = _parallel_clips_enabled()
    settings = Settings()
    prepare_state_dir(settings.worker_state_dir)
    liveness_file = settings.liveness_file
    tel = telemetry.build()
    tel.install()
    stop = threading.Event()

    def on_signal(signum: int, frame: FrameType | None) -> None:
        log.info("shutdown requested", extra={"signal": signal.Signals(signum).name})
        stop.set()

    signal.signal(signal.SIGTERM, on_signal)
    signal.signal(signal.SIGINT, on_signal)

    params = pika.URLParameters(settings.amqp_url.get_secret_value())
    params.heartbeat = 60
    params.blocked_connection_timeout = 300
    params.client_properties = {"connection_name": f"provider-worker {settings.worker_id}"}
    adapter: CapabilityProviderAdapter = _build_adapter(
        settings.s3_public_endpoint,
        video_enabled=queue == VIDEO_QUEUE,
        parallel_clips_enabled=parallel_clips_enabled,
    )
    storage = Storage(
        client_from(settings),
        settings.s3_bucket,
        settings.s3_upload_bucket,
        presign_client=(
            client_from(settings, settings.s3_public_endpoint)
            if settings.s3_public_endpoint
            else None
        ),
    )
    executor = ThreadPoolExecutor(max_workers=1, thread_name_prefix=JOB_THREAD_PREFIX)

    def parse_job(body: bytes) -> Any:
        return ProviderJob.model_validate_json(body).root

    control_client: ControlClient | None = None
    if queue == VIDEO_QUEUE:
        control_client = ControlClient(
            ControlConfig(
                amqp_url=settings.amqp_url.get_secret_value(),
                worker_id=settings.worker_id,
                initial_check_timeout_seconds=settings.control_initial_check_timeout_seconds,
            )
        )
        control_client.start()

    execute_job = make_execute_job(queue, storage, adapter, control=control_client)

    def make_consumer(connection: Any) -> Consumer:
        return Consumer(
            connection,
            storage=storage,
            worker_id=settings.worker_id,
            heartbeat_seconds=settings.heartbeat_seconds,
            stop=stop,
            executor=executor,
            liveness_file=liveness_file,
            queue=queue,
            exchange="provider",
            parse_job=parse_job,
            execute_job=execute_job,
            max_transient_redeliveries=MAX_TRANSIENT_REDELIVERIES,
        )

    def wait_alive(seconds: float) -> None:
        deadline = time.monotonic() + seconds
        while not stop.is_set() and (left := deadline - time.monotonic()) > 0:
            liveness_file.touch()
            stop.wait(min(left, 1.0))

    log.info("provider worker starting", extra={"workerId": settings.worker_id, "queue": queue})
    remove_leftovers()
    liveness_file.touch()
    try:
        Supervisor(
            connect=lambda: pika.BlockingConnection(params),
            make_consumer=make_consumer,
            stop=stop,
            wait=wait_alive,
        ).run()
    finally:
        if control_client is not None:
            control_client.close()
    executor.shutdown(wait=False, cancel_futures=True)
    busy = [thread for thread in threading.enumerate() if thread.name.startswith(JOB_THREAD_PREFIX)]
    for thread in busy:
        thread.join(1.0)
    stuck = any(thread.is_alive() for thread in busy)
    log.info("provider worker stopped", extra={"jobThreadStuck": stuck})
    tel.shutdown(TELEMETRY_FLUSH_SECONDS)
    if stuck:
        logging.shutdown()
        os._exit(0)
    return 0


def make_execute_job(
    queue: str,
    storage: Any,
    adapter: ScriptAdapter | SpeechAdapter | VideoAdapter,
    *,
    control: ControlClient | None = None,
) -> Callable[[Any, ProcessRunner, Callable[[VendorTaskReport | VendorWait], None]], Any]:
    """Runs one job; a job that reached the other pool's queue is answered, never executed.

    A clip job an older backend left on provider.jobs would otherwise get the fixture clip from
    provider-worker, which has no video vendor settings.
    """

    def execute_job(
        job: Any, runner: ProcessRunner, report: Callable[[VendorTaskReport | VendorWait], None]
    ) -> Any:
        runner.check()
        request = job.root if hasattr(job, "root") else job
        is_video = request.capability == VIDEO_CAPABILITY
        if queue == VIDEO_QUEUE and not is_video:
            raise PermanentError(
                "contract_violation",
                f"{request.capability} jobs are handled by provider-worker on provider.jobs",
            )
        if queue != VIDEO_QUEUE and is_video:
            raise PermanentError(
                "contract_violation",
                "generate_video jobs are handled by provider-video-worker on provider.video.jobs",
            )
        probes_needed = request.capability in {
            VIDEO_CAPABILITY,
            "generate_keyframe",
            "lipsync_video",
        }
        context = ExecutionContext(
            storage=storage,
            bucket=storage.bucket,
            output_prefix=request.outputPrefix,
            abort=runner,
            report=report,
            report_wait=report,
            probes=build_probe_registry(adapter, os.environ) if probes_needed else {},
            control=control if is_video else None,
            deadline_monotonic=runner.deadline_monotonic,
        )
        outcome = execute(ProviderJob(root=job), adapter, context)
        runner.check()
        return outcome

    return execute_job


def build_probe_registry(adapter: Any, environ: Mapping[str, str]) -> ProbeRegistry:
    """The vendors whose recorded jobs this worker may probe and attach to.

    A candidate of any other vendor is skipped, never probed. fal is available only when
    explicitly enabled and keyed, since no adapter here submits to it yet.
    """
    probes: dict[str, ProbeFn] = {
        adapter.video_identity().provider: lambda task_id, handle: adapter.probe_video(task_id),
        "seedream": lambda task_id, handle: adapter.probe_keyframe(task_id),
        "kling_lipsync": lambda task_id, handle: adapter.probe_lipsync(task_id),
    }
    fal_key = environ.get("FAL_KEY", "").strip()
    if environ.get("FAL_QUEUE_PROBE_ENABLED", "").strip().lower() == "true" and fal_key:
        suffixes = tuple(
            part.strip().lower()
            for part in environ.get("FAL_MEDIA_HOST_SUFFIXES", ".fal.media").split(",")
            if part.strip()
        )
        headers = {"Authorization": f"Key {fal_key}"}
        probes["fal"] = lambda task_id, handle: probe_fal_queue(
            handle, headers, urllib_fetch, suffixes
        )
    return probes


def _resolve_video_credentials(
    video_provider: str,
    generic_key: str,
    generic_url: str,
    generic_model: str,
) -> tuple[str, str, str]:
    if video_provider == PROVIDER_SEEDANCE:
        return (
            os.environ.get("SEEDANCE_API_KEY", "").strip() or generic_key,
            os.environ.get("SEEDANCE_BASE_URL", "").strip() or generic_url,
            os.environ.get("SEEDANCE_MODEL", "").strip() or generic_model,
        )
    if video_provider == PROVIDER_H3:
        return (
            os.environ.get("H3_API_KEY", "").strip() or generic_key,
            os.environ.get("H3_BASE_URL", "").strip() or generic_url,
            os.environ.get("H3_MODEL", "").strip() or generic_model,
        )
    if video_provider == PROVIDER_VEO:
        return (
            os.environ.get("VEO_API_KEY", "").strip() or generic_key,
            os.environ.get("VEO_BASE_URL", "").strip() or generic_url,
            os.environ.get("VEO_MODEL", "").strip() or generic_model,
        )
    if video_provider == PROVIDER_WAN:
        return (
            os.environ.get("WAN_API_KEY", "").strip() or generic_key,
            os.environ.get("WAN_BASE_URL", "").strip() or generic_url,
            os.environ.get("WAN_MODEL", "").strip() or generic_model,
        )
    if video_provider == PROVIDER_MINIMAX:
        return (
            os.environ.get("MINIMAX_API_KEY", "").strip()
            or os.environ.get("WAN_API_KEY", "").strip()
            or generic_key,
            os.environ.get("MINIMAX_BASE_URL", "").strip() or generic_url,
            os.environ.get("MINIMAX_MODEL", "").strip() or generic_model,
        )
    return generic_key, generic_url, generic_model


def _resolve_replicate_key(configured_video_provider: str, generic_video_key: str) -> str:
    explicit = os.environ.get("REPLICATE_API_TOKEN", "").strip()
    if explicit:
        return explicit
    if configured_video_provider == PROVIDER_MINIMAX:
        return (
            os.environ.get("MINIMAX_API_KEY", "").strip()
            or os.environ.get("WAN_API_KEY", "").strip()
            or generic_video_key
        )
    if configured_video_provider == PROVIDER_WAN:
        return os.environ.get("WAN_API_KEY", "").strip() or generic_video_key
    return ""


def _build_mc_adapters(
    configured_video_provider: str,
    generic_video_key: str,
) -> tuple[KeyframeAdapter | None, LipsyncAdapter | None]:
    replicate_key = _resolve_replicate_key(configured_video_provider, generic_video_key)
    if replicate_key:
        return (
            SeedreamKeyframeAdapter(SeedreamConfig(api_key=replicate_key)),
            KlingLipsyncAdapter(KlingLipsyncConfig(api_key=replicate_key)),
        )
    if configured_video_provider == PROVIDER_FIXTURE:
        return FixtureProviderAdapter(), FixtureProviderAdapter()
    return None, None


def _build_adapter(
    s3_public_endpoint: str = "",
    *,
    video_enabled: bool = True,
    parallel_clips_enabled: bool | None = None,
) -> CapabilityProviderAdapter:
    """Build independently configurable script and speech providers.

    `PROVIDER_ADAPTER` remains the backwards-compatible fallback for both selectors. New
    deployments should set `SCRIPT_PROVIDER` and `SPEECH_PROVIDER` explicitly.
    `s3_public_endpoint` is where a URL-reading video provider fetches the product image.
    """
    legacy = os.environ.get("PROVIDER_ADAPTER", PROVIDER_FIXTURE).strip().lower()
    script_provider = os.environ.get("SCRIPT_PROVIDER", "").strip().lower() or legacy
    speech_provider = os.environ.get("SPEECH_PROVIDER", "").strip().lower() or legacy
    configured_video_provider = os.environ.get(
        "VIDEO_PROVIDER", PROVIDER_FIXTURE
    ).strip().lower()
    if parallel_clips_enabled is None:
        parallel_clips_enabled = _parallel_clips_enabled()
    if video_enabled and parallel_clips_enabled and configured_video_provider not in {
        PROVIDER_WAN,
        PROVIDER_MINIMAX,
        PROVIDER_H3,
        PROVIDER_FIXTURE,
    }:
        raise RuntimeError(
            "AD_VIDEO_PARALLEL_CLIPS_ENABLED only supports VIDEO_PROVIDER 'wan', "
            f"'minimax', 'h3' or 'fixture', got '{configured_video_provider}'"
        )
    if video_enabled and configured_video_provider == PROVIDER_VEO:
        raise RuntimeError(
            "VIDEO_PROVIDER 'veo' cannot produce the 10 s Showroom clip (Veo offers 4, 6 or 8 s "
            "only); use 'minimax', 'seedance', 'h3', 'wan' or 'fixture'"
        )
    video_provider = configured_video_provider if video_enabled else PROVIDER_FIXTURE
    legacy_openai_key = os.environ.get("OPENAI_API_KEY", "").strip()
    script_api_key = (
        os.environ.get("SCRIPT_PROVIDER_API_KEY", "").strip() or legacy_openai_key
    )
    speech_api_key = (
        os.environ.get("SPEECH_PROVIDER_API_KEY", "").strip() or legacy_openai_key
    )
    legacy_base_url = os.environ.get("FLOWCORTEX_PROVIDER_BASE_URL", "").strip()
    script_base_url = (
        os.environ.get("SCRIPT_PROVIDER_BASE_URL", "").strip()
        or legacy_base_url
        or _OPENAI_BASE_URL
    )
    script_model = (
        os.environ.get("SCRIPT_PROVIDER_MODEL", "").strip()
        or os.environ.get("FLOWCORTEX_PROVIDER_SCRIPT_MODEL", "").strip()
        or _OPENAI_SCRIPT_MODEL
    )
    script_fallback_model = os.environ.get("SCRIPT_PROVIDER_FALLBACK_MODEL", "").strip() or None
    speech_base_url = (
        os.environ.get("SPEECH_PROVIDER_BASE_URL", "").strip()
        or legacy_base_url
        or _OPENAI_BASE_URL
    )
    speech_model = os.environ.get("SPEECH_PROVIDER_MODEL", "").strip() or _OPENAI_SCRIPT_MODEL
    generic_video_key = os.environ.get("VIDEO_PROVIDER_API_KEY", "").strip()
    generic_video_url = os.environ.get("VIDEO_PROVIDER_BASE_URL", "").strip()
    generic_video_model = os.environ.get("VIDEO_PROVIDER_MODEL", "").strip()
    video_api_key, video_base_url, video_model = _resolve_video_credentials(
        video_provider, generic_video_key, generic_video_url, generic_video_model
    )

    script_adapter = _build_script_adapter(
        script_provider,
        script_api_key,
        script_base_url,
        script_model,
        fallback_model=script_fallback_model,
        explicit=bool(os.environ.get("SCRIPT_PROVIDER", "").strip()),
    )
    speech_adapter = _build_speech_adapter(
        speech_provider, speech_api_key, speech_base_url, speech_model
    )
    video_adapter = _build_video_adapter(
        video_provider, video_api_key, video_base_url, video_model, s3_public_endpoint
    )
    keyframe_adapter, lipsync_adapter = _build_mc_adapters(
        configured_video_provider, generic_video_key
    )
    log.info(
        "provider adapters selected",
        extra={
            "scriptProvider": script_provider,
            "speechProvider": speech_provider,
            "videoProvider": video_provider,
        },
    )
    return CapabilityProviderAdapter(
        script_adapter,
        speech_adapter,
        video_adapter,
        keyframe_adapter=keyframe_adapter,
        lipsync_adapter=lipsync_adapter,
    )


def _build_script_adapter(
    provider: str,
    api_key: str,
    base_url: str,
    model: str,
    *,
    fallback_model: str | None = None,
    explicit: bool = False,
) -> ScriptAdapter:
    if provider == PROVIDER_OPENAI:
        return select_adapter(
            provider,
            api_key,
            base_url=base_url,
            model=model,
            fallback_model=fallback_model,
        )
    if provider == PROVIDER_FIXTURE:
        return FixtureProviderAdapter()
    if provider == PROVIDER_EDGE:
        if explicit:
            raise RuntimeError(
                f"Unknown SCRIPT_PROVIDER '{provider}'; accepted values: "
                f"{PROVIDER_FIXTURE}, {PROVIDER_OPENAI}"
            )
        log.warning(
            "EDGE has no script generation; falling back to the fixture adapter"
        )
        return FixtureProviderAdapter()
    raise RuntimeError(
        f"Unknown SCRIPT_PROVIDER '{provider}'; accepted values: "
        f"{PROVIDER_FIXTURE}, {PROVIDER_OPENAI}"
    )


def _build_speech_adapter(
    provider: str, api_key: str, base_url: str, model: str
) -> SpeechAdapter:
    if provider == PROVIDER_AZURE:
        primary = AzureSpeechAdapter(azure_config_from_env())
        fallback_name = os.environ.get("SPEECH_FALLBACK_PROVIDER", PROVIDER_EDGE).strip().lower()
        if fallback_name == PROVIDER_EDGE:
            return FallbackSpeechAdapter(
                primary=primary, fallback=EdgeSpeechAdapter(config_from_env())
            )
        if fallback_name in {"", "none", "off", "false"}:
            return primary
        raise RuntimeError(
            f"Unknown SPEECH_FALLBACK_PROVIDER '{fallback_name}'; "
            f"accepted values: {PROVIDER_EDGE}, none"
        )
    if provider == PROVIDER_EDGE:
        return EdgeSpeechAdapter(config_from_env())
    if provider == PROVIDER_VIENEU:
        return VieneuSpeechAdapter(vieneu_config_from_env())
    if provider == PROVIDER_OPENAI:
        # Backwards compatibility: this adapter fails generate_speech explicitly until implemented.
        return select_adapter(provider, api_key, base_url=base_url, model=model)
    if provider == PROVIDER_FIXTURE:
        return FixtureProviderAdapter()
    raise RuntimeError(
        f"Unknown SPEECH_PROVIDER '{provider}'; accepted values: "
        f"{PROVIDER_FIXTURE}, {PROVIDER_AZURE}, {PROVIDER_EDGE}, {PROVIDER_VIENEU}, "
        f"{PROVIDER_OPENAI}"
    )


def _require_public_endpoint(s3_public_endpoint: str) -> None:
    endpoint = urlparse(s3_public_endpoint.strip())
    if endpoint.scheme != "https" or not endpoint.netloc:
        raise RuntimeError(
            "Seedance/Wan read the product image from a public HTTPS URL: set "
            "S3_PUBLIC_ENDPOINT to the public object-store URL (https://media.<domain>)"
        )


def _build_video_adapter(
    provider: str, api_key: str, base_url: str, model: str, s3_public_endpoint: str = ""
) -> VideoAdapter:
    if provider == PROVIDER_SEEDANCE:
        if not api_key:
            raise RuntimeError("Seedance video provider requires SEEDANCE_API_KEY")
        if not base_url:
            raise RuntimeError("Seedance video provider requires SEEDANCE_BASE_URL")
        _require_public_endpoint(s3_public_endpoint)
        return SeedanceAdapter(
            SeedanceConfig(
                api_key=api_key,
                base_url=base_url,
                model=model or "doubao-seedance-1-5-pro-251215",
                resolution=os.environ.get("SEEDANCE_RESOLUTION", "480p").strip().lower(),
                request_timeout_seconds=float(
                    os.environ.get("VIDEO_PROVIDER_REQUEST_TIMEOUT_SECONDS", "60")
                ),
                poll_interval_seconds=float(
                    os.environ.get("VIDEO_PROVIDER_POLL_INTERVAL_SECONDS", "5")
                ),
                poll_timeout_seconds=float(
                    os.environ.get("VIDEO_PROVIDER_POLL_TIMEOUT_SECONDS", "480")
                ),
            )
        )
    if provider == PROVIDER_H3:
        if not api_key:
            raise RuntimeError("H3 video provider requires H3_API_KEY")
        if not base_url:
            raise RuntimeError("H3 video provider requires H3_BASE_URL")
        if urlparse(base_url).scheme != "https":
            raise RuntimeError("H3_BASE_URL must be an https URL")
        _require_public_endpoint(s3_public_endpoint)
        # Default: the service host plus Xood's Mumbai S3 buckets, where H3 puts finished clips.
        suffixes = tuple(
            item.strip()
            for item in os.environ.get("H3_VIDEO_HOST_SUFFIXES", "").split(",")
            if item.strip()
        ) or (urlparse(base_url).hostname or "", ".s3.ap-south-1.amazonaws.com")
        return H3Adapter(
            H3Config(
                api_key=api_key,
                base_url=base_url,
                model=model or "minimax-h3",
                allowed_video_host_suffixes=suffixes,
                request_timeout_seconds=float(
                    os.environ.get("VIDEO_PROVIDER_REQUEST_TIMEOUT_SECONDS", "60")
                ),
                poll_timeout_seconds=float(
                    os.environ.get("VIDEO_PROVIDER_POLL_TIMEOUT_SECONDS", "1800")
                ),
                no_capacity_give_up_seconds=float(
                    os.environ.get("H3_NO_CAPACITY_GIVE_UP_SECONDS", "600")
                ),
            )
        )
    if provider == PROVIDER_VEO:
        if not api_key:
            raise RuntimeError("Veo video provider requires VEO_API_KEY")
        return VeoAdapter(
            VeoConfig(
                api_key=api_key,
                base_url=base_url or "https://generativelanguage.googleapis.com/v1beta",
                model=model or "veo-3.1-fast-generate-preview",
                request_timeout_seconds=float(
                    os.environ.get("VIDEO_PROVIDER_REQUEST_TIMEOUT_SECONDS", "60")
                ),
                poll_interval_seconds=float(
                    os.environ.get("VIDEO_PROVIDER_POLL_INTERVAL_SECONDS", "10")
                ),
                poll_timeout_seconds=float(
                    os.environ.get("VIDEO_PROVIDER_POLL_TIMEOUT_SECONDS", "480")
                ),
            )
        )
    if provider == PROVIDER_WAN:
        if not api_key:
            raise RuntimeError("Wan video provider requires WAN_API_KEY")
        return WanAdapter(
            WanConfig(
                api_key=api_key,
                base_url=base_url or "https://api.replicate.com/v1",
                model=model or "wan-video/wan-2.2-5b-fast",
                resolution=os.environ.get("WAN_RESOLUTION", "480p").strip().lower(),
                frames_per_second=int(os.environ.get("WAN_FRAMES_PER_SECOND", "24")),
                num_frames=int(os.environ.get("WAN_NUM_FRAMES", "121")),
                request_timeout_seconds=float(
                    os.environ.get("VIDEO_PROVIDER_REQUEST_TIMEOUT_SECONDS", "60")
                ),
                poll_interval_seconds=float(
                    os.environ.get("VIDEO_PROVIDER_POLL_INTERVAL_SECONDS", "5")
                ),
                poll_timeout_seconds=float(
                    os.environ.get("VIDEO_PROVIDER_POLL_TIMEOUT_SECONDS", "480")
                ),
            )
        )
    if provider == PROVIDER_MINIMAX:
        if not api_key:
            raise RuntimeError("MiniMax video provider requires MINIMAX_API_KEY")
        duration = int(os.environ.get("MINIMAX_DURATION", "5"))
        if duration != 5:
            raise RuntimeError(
                f"MiniMax video provider requires MINIMAX_DURATION=5, got {duration}"
            )
        adapter = MinimaxAdapter(
            MinimaxConfig(
                api_key=api_key,
                base_url=base_url or "https://api.replicate.com/v1",
                model=model or "minimax/h3-lite",
                resolution=os.environ.get("MINIMAX_RESOLUTION", "768P").strip().upper(),
                duration=duration,
                request_timeout_seconds=float(
                    os.environ.get("VIDEO_PROVIDER_REQUEST_TIMEOUT_SECONDS", "60")
                ),
                poll_interval_seconds=float(
                    os.environ.get("VIDEO_PROVIDER_POLL_INTERVAL_SECONDS", "5")
                ),
                poll_timeout_seconds=float(
                    os.environ.get("VIDEO_PROVIDER_POLL_TIMEOUT_SECONDS", "480")
                ),
            )
        )
        adapter.video_identity()
        return adapter
    if provider == PROVIDER_FIXTURE:
        return FixtureProviderAdapter()
    raise RuntimeError(
        f"Unknown VIDEO_PROVIDER '{provider}'; accepted values: "
        f"{PROVIDER_FIXTURE}, {PROVIDER_SEEDANCE}, {PROVIDER_VEO}, {PROVIDER_WAN}, "
        f"{PROVIDER_MINIMAX}, {PROVIDER_H3}"
    )


if __name__ == "__main__":
    sys.exit(main())
