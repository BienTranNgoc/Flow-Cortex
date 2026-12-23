"""FLUX.1-schnell engine (diffusers) sized for a free Colab T4.

Recipe, from the T4 findings: NF4 (bitsandbytes) transformer and T5 encoder, float16 (a T4 has
no bf16), every module kept on the GPU, VAE slicing and tiling, 4 steps, guidance 0,
max_sequence_length 256.
`requirements-flux.txt` pins a diffusers release that contains the fp16 NaN fix (PR #9097). torch,
diffusers and transformers are imported only inside `load_flux_engine`, so fixture mode and the
tests never load them.
"""

from __future__ import annotations

import io
import os
from collections.abc import Callable
from typing import Any

DEFAULT_MODEL = "black-forest-labs/FLUX.1-schnell"
STEPS = 4
GUIDANCE = 0.0
MAX_SEQUENCE_LENGTH = 256


def model_id() -> str:
    return os.environ.get("IMAGE_SERVER_MODEL", "").strip() or DEFAULT_MODEL


class FluxEngine:
    """Calls an already built pipeline; `make_generator(seed)` yields the seeded torch generator."""

    def __init__(self, pipeline: Any, make_generator: Callable[[int], Any]) -> None:
        self._pipeline = pipeline
        self._make_generator = make_generator

    def generate(self, prompt: str, n: int, width: int, height: int, seed: int) -> list[bytes]:
        images: list[bytes] = []
        for index in range(n):
            result = self._pipeline(
                prompt=prompt,
                width=width,
                height=height,
                num_inference_steps=STEPS,
                guidance_scale=GUIDANCE,
                max_sequence_length=MAX_SEQUENCE_LENGTH,
                generator=self._make_generator(seed + index),
            )
            buffer = io.BytesIO()
            result.images[0].save(buffer, format="PNG")
            images.append(buffer.getvalue())
        return images


def load_flux_engine() -> FluxEngine:
    import torch
    from diffusers import BitsAndBytesConfig as DiffusersBnb
    from diffusers import FluxPipeline, FluxTransformer2DModel
    from transformers import BitsAndBytesConfig as TransformersBnb
    from transformers import T5EncoderModel

    name = model_id()
    dtype = torch.float16

    def nf4(config_class: Any) -> Any:
        return config_class(
            load_in_4bit=True, bnb_4bit_quant_type="nf4", bnb_4bit_compute_dtype=dtype
        )

    transformer = FluxTransformer2DModel.from_pretrained(
        name, subfolder="transformer", quantization_config=nf4(DiffusersBnb), torch_dtype=dtype
    )
    text_encoder_2 = T5EncoderModel.from_pretrained(
        name,
        subfolder="text_encoder_2",
        quantization_config=nf4(TransformersBnb),
        torch_dtype=dtype,
    )
    pipeline = FluxPipeline.from_pretrained(
        name, transformer=transformer, text_encoder_2=text_encoder_2, torch_dtype=dtype
    )
    # No CPU offload: it parks every module in host RAM at once (about 12.8 GB), more than a free
    # Colab VM has to spare. All modules fit the T4 together (peak about 14.1 of 15 GiB).
    pipeline.to("cuda")
    pipeline.vae.enable_slicing()
    pipeline.vae.enable_tiling()
    return FluxEngine(pipeline, lambda seed: torch.Generator("cpu").manual_seed(seed))
