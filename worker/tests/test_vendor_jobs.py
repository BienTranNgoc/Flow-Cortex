from __future__ import annotations

from typing import Any, Literal
from uuid import UUID, uuid4

import pytest

from flowcortex_worker.errors import TransientError
from flowcortex_worker.provider.__main__ import build_probe_registry
from flowcortex_worker.provider.adapter import FixtureProviderAdapter, VideoIdentity, VideoRequest
from flowcortex_worker.provider.contracts.provider_job import VendorCandidate
from flowcortex_worker.provider.vendor_jobs import (
    ProbeRegistry,
    VendorJobTimeout,
    canonical_json,
    fingerprint_document,
    select_attach,
    vendor_fingerprint,
    vendor_scope,
)

REVISION_A = UUID("a71ea3ba-d72a-4c2c-985c-3a7fd98853c4")
REVISION_B = UUID("11111111-1111-1111-1111-111111111111")
DASHSCOPE = "https://dashscope-intl.aliyuncs.com/api/v1"
BYTEPLUS = "https://ark.ap-southeast.bytepluses.com/api/v3"
IDENTITY = VideoIdentity("seedance", "seedance-1.5-pro", 5, "9:16", "480p", False)


def scope(base_url: str = DASHSCOPE, key: str = "sk-one") -> dict[str, str]:
    return vendor_scope(base_url, key)


def fingerprint(
    request: VideoRequest | None = None,
    identity: VideoIdentity = IDENTITY,
    vendor: dict[str, str] | None = None,
) -> str:
    return vendor_fingerprint(
        identity, vendor or scope(), request or VideoRequest("a cap", REVISION_A)
    )


def test_same_ask_in_two_runs_has_one_fingerprint() -> None:
    first = VideoRequest("a cap", REVISION_A, reference_image_bytes=b"image-bytes")
    second = VideoRequest(
        "a cap",
        REVISION_B,
        reference_image_url="https://other.example/signed",
        reference_image_bytes=b"image-bytes",
    )

    assert fingerprint(first) == fingerprint(second)
    assert len(fingerprint(first)) == 64


def test_fingerprint_separates_vendor_platforms_and_rotated_keys() -> None:
    base = fingerprint()

    assert fingerprint(vendor=scope(BYTEPLUS)) != base
    assert fingerprint(vendor=scope(key="sk-two")) != base
    document = canonical_json(
        fingerprint_document(IDENTITY, scope(key="sk-secret"), VideoRequest("a", REVISION_A))
    )
    assert "sk-secret" not in document


def test_fingerprint_separates_model_prompt_and_image() -> None:
    base = fingerprint()
    lite = VideoIdentity("seedance", "seedance-1.0-lite", 5, "9:16", "480p", False)

    assert fingerprint(identity=lite) != base
    assert fingerprint(VideoRequest("another prompt", REVISION_A)) != base
    with_image = VideoRequest("a cap", REVISION_A, reference_image_bytes=b"one")
    other_image = VideoRequest("a cap", REVISION_A, reference_image_bytes=b"two")
    assert fingerprint(with_image) != base
    assert fingerprint(with_image) != fingerprint(other_image)


H3_IDENTITY = VideoIdentity("h3", "minimax-h3", 5, "9:16", "480p", False)
MINIMAX_IDENTITY = VideoIdentity("minimax", "minimax/h3-lite", 5, "9:16", "480P", False)
# Fingerprints recorded while the h3 adapter still sent the first image as the first frame.
OLD_H3_ONE_IMAGE = "f1ba7b072a23caa702e9eedcb9845c5362ab1e5ee644d5fe713ec20adcc388bc"
OLD_H3_TWO_IMAGES = "7b8d95c1e6fecc8e17804b2f51fff0251eddf6a128ed9cd05fdd6710ee777d82"
OLD_H3_TWO_IMAGES_SENT = "255b1198721e8b22b436c6a6188f71c1a05c2d519de2afcdc2ebd684e81a9ac8"
OLD_H3_WITH_FIRST_FRAME = "bba2ab3e183d693bb985a1a977a5a03641cbcc8102b1aaef3f014db83576695e"
OLD_MINIMAX_TWO_IMAGES = "9989f70ddf9177f99883c171e0c4a12af3301278dc2b22ccb517a94644a0ebf7"


def with_images(*images: bytes, first_frame: bytes | None = None) -> VideoRequest:
    return VideoRequest(
        "a cap",
        REVISION_A,
        reference_image_bytes=images[0],
        reference_images=images,
        first_frame_image_bytes=first_frame,
    )


@pytest.mark.parametrize(
    ("images", "old"),
    [
        ((b"one",), OLD_H3_ONE_IMAGE),
        ((b"one", b"two"), OLD_H3_TWO_IMAGES),
        ((b"one", b"two"), OLD_H3_TWO_IMAGES_SENT),
    ],
)
def test_an_h3_ask_does_not_match_a_clip_whose_first_image_was_the_first_frame(
    images: tuple[bytes, ...], old: str
) -> None:
    current = fingerprint(with_images(*images), H3_IDENTITY)
    probes = Probes({"cgt-1": "succeeded"})

    picked = select_attach(
        [candidate(fp=old, vendor="h3")],
        current,
        probes.registry("h3"),
        lambda c, status: None,
    )

    assert current != old
    assert picked is None
    assert probes.calls == []


def test_other_fingerprints_keep_their_recorded_value() -> None:
    with_first_frame = with_images(b"one", b"two", first_frame=b"kf")
    assert fingerprint(with_first_frame, H3_IDENTITY) == OLD_H3_WITH_FIRST_FRAME
    assert fingerprint(with_images(b"one", b"two"), MINIMAX_IDENTITY) == OLD_MINIMAX_TWO_IMAGES


def test_only_an_h3_ask_with_images_and_no_first_frame_carries_the_marker() -> None:
    def marked(request: VideoRequest, identity: VideoIdentity) -> bool:
        return "imagesSentAsReferences" in fingerprint_document(identity, scope(), request)

    assert marked(with_images(b"one", b"two"), H3_IDENTITY)
    assert marked(with_images(b"one"), H3_IDENTITY)
    assert not marked(VideoRequest("a cap", REVISION_A), H3_IDENTITY)
    assert not marked(with_images(b"one", b"two", first_frame=b"kf"), H3_IDENTITY)
    assert not marked(with_images(b"one", b"two"), MINIMAX_IDENTITY)


def test_canonical_json_ignores_key_order() -> None:
    assert canonical_json({"b": 1, "a": {"y": 2, "x": 3}}) == canonical_json(
        {"a": {"x": 3, "y": 2}, "b": 1}
    )


def candidate(
    *,
    fp: str,
    vendor: str = "seedance",
    job: str = "cgt-1",
    handle: Any = None,
) -> VendorCandidate:
    return VendorCandidate.model_construct(
        vendorTaskId=uuid4(),
        vendor=vendor,
        model="seedance-1.5-pro",
        fingerprint=fp,
        vendorJobId=job,
        handle={} if handle is None else handle,
    )


class Probes:
    def __init__(self, answers: dict[str, Any]) -> None:
        self.answers = answers
        self.calls: list[str] = []

    def registry(self, vendor: str = "seedance") -> ProbeRegistry:
        def probe(job: str, handle: dict[str, Any]) -> Any:
            self.calls.append(job)
            answer = self.answers[job]
            if isinstance(answer, Exception):
                raise answer
            return answer

        return {vendor: probe}


Verdicts = list[tuple[str, Literal["failed", "expired", "gone"]]]


def attach(candidates: list[VendorCandidate], probes: ProbeRegistry) -> tuple[Any, Verdicts]:
    verdicts: Verdicts = []
    picked = select_attach(
        candidates,
        FP,
        probes,
        lambda c, status: verdicts.append((c.vendorJobId, status)),
    )
    return picked, verdicts


FP = "a" * 64
OTHER = "b" * 64


def test_a_running_candidate_is_attached() -> None:
    probes = Probes({"cgt-1": "running"})
    picked, verdicts = attach([candidate(fp=FP)], probes.registry())

    assert picked is not None and picked.vendorJobId == "cgt-1"
    assert verdicts == []


def test_a_succeeded_candidate_is_reused() -> None:
    picked, _ = attach([candidate(fp=FP)], Probes({"cgt-1": "succeeded"}).registry())

    assert picked is not None


def test_a_mismatched_fingerprint_is_skipped_without_probing() -> None:
    probes = Probes({"cgt-1": "running"})
    picked, verdicts = attach([candidate(fp=OTHER)], probes.registry())

    assert picked is None
    assert probes.calls == []
    assert verdicts == []


@pytest.mark.parametrize("dead", ["failed", "expired", "gone"])
def test_a_dead_candidate_is_reported_and_the_next_is_tried(dead: str) -> None:
    probes = Probes({"cgt-1": dead, "cgt-2": "running"})
    picked, verdicts = attach(
        [candidate(fp=FP, job="cgt-1"), candidate(fp=FP, job="cgt-2")], probes.registry()
    )

    assert picked is not None and picked.vendorJobId == "cgt-2"
    assert verdicts == [("cgt-1", dead)]


@pytest.mark.parametrize("failure", [TransientError("HTTP 503"), TimeoutError("slow")])
def test_a_probe_that_cannot_answer_attaches(failure: Exception) -> None:
    picked, verdicts = attach([candidate(fp=FP)], Probes({"cgt-1": failure}).registry())

    assert picked is not None
    assert verdicts == []


def test_a_handle_that_is_not_an_object_is_reported_gone() -> None:
    probes = Probes({"cgt-1": "running"})
    picked, verdicts = attach([candidate(fp=FP, handle="not-an-object")], probes.registry())

    assert picked is None
    assert verdicts == [("cgt-1", "gone")]
    assert probes.calls == []


def test_a_vendor_without_a_probe_is_skipped() -> None:
    picked, verdicts = attach(
        [candidate(fp=FP, vendor="fal")], Probes({"cgt-1": "running"}).registry("seedance")
    )

    assert picked is None
    assert verdicts == []


def test_no_candidates_means_submit() -> None:
    picked, _ = attach([], Probes({}).registry())

    assert picked is None


def test_fal_probe_is_registered_only_when_enabled_and_keyed() -> None:
    adapter = FixtureProviderAdapter()

    assert "fal" not in build_probe_registry(adapter, {})
    assert "fal" not in build_probe_registry(adapter, {"FAL_KEY": "k"})
    assert "fal" not in build_probe_registry(adapter, {"FAL_QUEUE_PROBE_ENABLED": "true"})
    assert "fal" not in build_probe_registry(
        adapter, {"FAL_QUEUE_PROBE_ENABLED": "false", "FAL_KEY": "k"}
    )
    enabled = build_probe_registry(adapter, {"FAL_QUEUE_PROBE_ENABLED": "true", "FAL_KEY": "k"})
    assert "fal" in enabled
    assert "fixture" in enabled


def test_a_timeout_names_the_vendor_and_the_ledger_row() -> None:
    error = VendorJobTimeout("seedance", "cgt-1", ledger_id="row-1")

    assert "seedance" in str(error) and "row-1" in str(error)
    assert error.exhausted_code == "provider_timeout"
