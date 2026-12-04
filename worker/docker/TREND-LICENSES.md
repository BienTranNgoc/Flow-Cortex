# Trend worker image: third-party components

The `trend-runtime` image of `worker/Dockerfile` runs the `role_suggest` person detector and the
`track_roles` SAM 2.1 tracker. This file is copied into the image at `/app/licenses/`. Each
package ships its own licence text in its `dist-info`; the models ship no text, so their licence
and origin are recorded here.

| Component | Version | Licence | Origin |
|---|---|---|---|
| RT-DETR `PekingU/rtdetr_r50vd` (`config.json`, `preprocessor_config.json`, `model.safetensors`) | Hugging Face revision `df939e661d8c` | Apache-2.0 (model card) | https://huggingface.co/PekingU/rtdetr_r50vd/tree/df939e661d8c52e80608d1ec566561aabd25a4e7 |
| transformers | 4.46.3 | Apache-2.0 | https://pypi.org/project/transformers/ |
| tokenizers | 0.20.3 | Apache-2.0 | https://pypi.org/project/tokenizers/ |
| safetensors | 0.4.5 | Apache-2.0 | https://pypi.org/project/safetensors/ |
| huggingface-hub | 0.26.5 | Apache-2.0 | https://pypi.org/project/huggingface-hub/ |
| regex | 2026.12.2 | Apache-2.0 AND CNRI-Python | https://pypi.org/project/regex/ |
| tqdm | 4.70.1 | MPL-2.0 AND MIT | https://pypi.org/project/tqdm/ |
| PyYAML | 6.0.4 | MIT | https://pypi.org/project/PyYAML/ |
| SAM 2 code (`facebookresearch/sam2`, installed as `SAM-2` 1.0) | commit `2b90b9f5` | Apache-2.0 | https://github.com/facebookresearch/sam2/tree/2b90b9f5ceec907a1c18123530e92e794ad901a4 |
| SAM 2.1 tiny checkpoint `sam2.1_hiera_tiny.pt` (`facebook/sam2.1-hiera-tiny`) | Hugging Face revision `de431c40` | apache-2.0 (model card) | https://huggingface.co/facebook/sam2.1-hiera-tiny/tree/de431c4043854a71d8101e17995dfe596bf101a5 |
| torch | 2.5.1+cpu | BSD-3-Clause | https://download.pytorch.org/whl/cpu |
| torchvision | 0.20.1+cpu | BSD-3-Clause | https://download.pytorch.org/whl/cpu |
| hydra-core | 1.3.2 | MIT | https://pypi.org/project/hydra-core/ |
| omegaconf | 2.3.0 | BSD-3-Clause | https://pypi.org/project/omegaconf/ |
| antlr4-python3-runtime (source distribution) | 4.9.3 | BSD-3-Clause | https://pypi.org/project/antlr4-python3-runtime/ |
| iopath (source distribution) | 0.1.10 | MIT | https://pypi.org/project/iopath/ |
| portalocker | 4.4.2 | BSD-3-Clause | https://pypi.org/project/portalocker/ |
| numpy | 1.26.4 | BSD-3-Clause | https://pypi.org/project/numpy/ |
| Pillow | 13.0.0 | MIT-CMU | https://pypi.org/project/pillow/ |

The transitive packages of the torch set (filelock, fsspec, Jinja2, MarkupSafe, mpmath, networkx,
setuptools, sympy, typing-extensions) and of the worker itself are permissive
(MIT, BSD, Apache-2.0, PSF) with three exceptions that are not part of the detector: certifi
(MPL-2.0), edge-tts (LGPL-3.0, dynamically imported by the worker as a library) and yt-dlp
(Unlicense). The list comes from the venv of the image's install steps, with this command (standard
library only):

```
python -I -c "
import importlib.metadata as md
for d in sorted(md.distributions(), key=lambda d: d.metadata['Name'].lower()):
    m = d.metadata
    print(m['Name'], d.version, m.get('License-Expression') or [c for c in (m.get_all('Classifier') or []) if c.startswith('License ::')])
"
```

## YOLO and ultralytics

YOLO and ultralytics are deliberately not used: ultralytics is AGPL-3.0, which would extend its
source-disclosure terms to the service that runs it. RT-DETR under Apache-2.0 detects the same
`person` class without that obligation.

## Engine test photo

`worker/tests/engines/fixtures/one_person.jpg` is not part of the image; it is the input of the
engine test that runs the real model on a photo of one person.

- Title: "Man standing on street (Unsplash).jpg"
- Author: chelsea ferenando (https://unsplash.com/@chelferen)
- Licence: CC0 1.0 (published on Unsplash in 2017, before Unsplash's own licence; Wikimedia Commons
  tags the file CC0)
- Source: https://commons.wikimedia.org/wiki/File:Man_standing_on_street_(Unsplash).jpg, also
  https://unsplash.com/photos/r_-M00daj2Y
- The committed file is the unmodified 960x540 thumbnail
  https://upload.wikimedia.org/wikipedia/commons/thumb/c/cc/Man_standing_on_street_%28Unsplash%29.jpg/960px-Man_standing_on_street_%28Unsplash%29.jpg

Every downloaded model file is verified against a sha256 digest pinned in `worker/Dockerfile`, so a
moved or replaced file fails the image build.
