"""Script and storyboard generation capability handlers."""

from __future__ import annotations

from ..adapter import ScriptAdapter, StoryboardRequest
from ..contracts.provider_job import (
    GenerateScriptJob,
    GenerateSpeechJob,
    GenerateStoryboardJob,
    GenerateVideoJob,
)
from .media_helpers import _fetch_reference_image, _fetch_reference_images
from .types import ExecutionContext, ProviderOutcome, UnsupportedCapability


def _generate_script(
    job: GenerateScriptJob | GenerateStoryboardJob | GenerateSpeechJob | GenerateVideoJob,
    adapter: ScriptAdapter,
    context: ExecutionContext,
) -> ProviderOutcome:
    if not isinstance(job, GenerateScriptJob):
        raise UnsupportedCapability("generate_script received the wrong job shape")
    script = adapter.generate_script(
        job.params.payload,
        _fetch_reference_image(job, context),
        abort=context.abort,
        deadline_monotonic=context.deadline_monotonic,
    )
    return ProviderOutcome(
        data={"profile": "product_ad_v1", "language": "vi", "script": script}
    )


def _generate_storyboard(
    job: GenerateScriptJob | GenerateStoryboardJob | GenerateSpeechJob | GenerateVideoJob,
    adapter: ScriptAdapter,
    context: ExecutionContext,
) -> ProviderOutcome:
    if not isinstance(job, GenerateStoryboardJob):
        raise UnsupportedCapability("generate_storyboard received the wrong job shape")
    payload = job.params.payload
    reference_images = _fetch_reference_images(job, context)
    storyboard = adapter.generate_storyboard(
        StoryboardRequest(
            payload.script,
            payload.sourceRevisionId,
            template_id=payload.templateId,
            scene_preset=payload.scenePreset,
            scene_note=payload.sceneNote,
            mc_hook_script=payload.mcHookScript,
            product_close_script=payload.productCloseScript,
            reference_roles=tuple(item.key for item in job.inputs or ()),
        ),
        reference_image=reference_images[0] if reference_images else None,
        reference_images=reference_images,
        abort=context.abort,
        deadline_monotonic=context.deadline_monotonic,
    )
    data = {
        "profile": "product_ad_storyboard_v1",
        "sourceRevisionId": str(payload.sourceRevisionId),
        "scene1Prompt": storyboard.scene_1_prompt,
        "scene2Prompt": storyboard.scene_2_prompt,
    }
    return ProviderOutcome(data=data)
