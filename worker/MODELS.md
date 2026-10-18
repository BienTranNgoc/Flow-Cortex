# Bundled models

The media worker image downloads these model files at build time (`worker/Dockerfile`, stage
`build-media`) and copies them to `/models`; the running worker has no network. Only models
whose licence allows commercial use are bundled. A model under non-commercial terms, or whose
weights state no licence, is never added here.

| Model | Used by | Source | Licence | Size |
|---|---|---|---|---|
| faster-whisper `small` (CTranslate2 conversion of OpenAI Whisper small) | `transcribe` (Chinese segments), `compose_dub` (Vietnamese word timing) | https://huggingface.co/Systran/faster-whisper-small, downloaded with `faster_whisper.download_model("small")` to `/models/faster-whisper-small` | MIT ("License: mit" on the model card; Whisper weights are MIT, https://github.com/openai/whisper/blob/main/LICENSE) | 486 MB |
| UVR-MDX-NET-Inst_HQ_3 (`UVR-MDX-NET-Inst_HQ_3.onnx`) | `separate_audio` (music without the voice) | https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/UVR-MDX-NET-Inst_HQ_3.onnx, downloaded with `audio-separator --download_model_only` to `/models/audio-separator` | MIT (https://github.com/Anjok07/ultimatevocalremovergui: "please honor the MIT license by providing credit to UVR and its developers") | 67 MB |
| Silero VAD (`silero_vad_v6.onnx`, shipped inside the `faster-whisper` wheel) | `transcribe` (skips stretches without speech) | https://github.com/snakers4/silero-vad, via https://pypi.org/project/faster-whisper/ | MIT (https://github.com/snakers4/silero-vad/blob/master/LICENSE) | 1.2 MB |

## Credits

The music separation model is by **Ultimate Vocal Remover (UVR) and its developers**
(https://github.com/Anjok07/ultimatevocalremovergui), used under the MIT licence.

Speech recognition uses OpenAI Whisper `small` (MIT) in the CTranslate2 format published by
SYSTRAN (MIT), run with faster-whisper (MIT).
