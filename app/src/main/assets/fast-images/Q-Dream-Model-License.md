# Q-P1NG Q-Dream Model License

Version 1.0 — 14 October 2026

Copyright © 2026 Q-P1NG.

## 1. Definitions

- **"Q-P1NG Contributions"** means the work of Q-P1NG contained in this repository: the conversion of the Upstream
  Components to the Q-Dream format, their int8 and w8a16 quantization and calibration, the Qualcomm NPU context
  binaries compiled for specific Snapdragon chips, the Q-Dream bundle format (`bundle.json`), the packaging, the model
  cards and the documentation.
- **"Upstream Components"** means the third-party works from which the Bundles are derived or which they include,
  listed in `NOTICE.md`, each under its own license (copies in `licenses/`).
- **"Bundles"** means the folders of this repository, each combining Q-P1NG Contributions with Upstream Components.
- **"You"** means any person or entity exercising rights under this License.

## 2. Grant

Subject to the terms of this License, Q-P1NG grants You a worldwide, royalty-free, non-exclusive license, irrevocable
except as provided in Section 7, to use, reproduce, modify, distribute and sublicense the Bundles, including for
commercial purposes, provided that You comply with Sections 3, 4 and 5.

## 3. Attribution

If You distribute the Bundles, modified Bundles, or a product or service that includes or downloads them, You must:

1. include a copy of this License and of `NOTICE.md`;
2. display the attribution **"Q-Dream models by Q-P1NG — https://huggingface.co/Q-P1NG/qdream-models"** in a reasonable
   place, such as the documentation, an about or licenses screen, or the model card;
3. state any changes You made to the Bundles.

## 4. Upstream licenses and use-based restrictions

The Bundles are Derivatives of Stable Diffusion 1.5 checkpoints licensed under the **CreativeML Open RAIL-M** (listed
in `NOTICE.md`) and include work licensed under the **CreativeML Open RAIL++-M** (LCM-LoRA for Stable Diffusion 1.5)
and the **MIT License** (TAESD, CLIP tokenizer). Those licenses continue to apply to the Upstream Components. This License does not
limit the rights they grant and does not remove the conditions they impose. In particular:

1. You may not use the Bundles, or any output generated with them, for the restricted uses listed in **Attachment A** of
   the CreativeML Open RAIL-M (`licenses/CreativeML-OpenRAIL-M.txt`) and of the CreativeML Open RAIL++-M
   (`licenses/CreativeML-OpenRAIL++-M-LCM-LoRA.txt`);
2. if You distribute the Bundles or make them available to users, You must include those use-based restrictions as an
   enforceable provision in the agreement that governs the use or distribution, and require Your users to comply with them;
3. You must retain all copyright, license and attribution notices of the Upstream Components.

## 5. Names and trademarks

This License does not grant permission to use the names, logos or trademarks "Q-P1NG", "Q-Dream" or "Q-Brain", except
as required by Section 3 and to describe truthfully the origin of the Bundles. Modified Bundles must not be presented as
official Q-P1NG releases.

## 6. Generated content

Q-P1NG claims no rights in the images You generate with the Bundles. You are responsible for the content You generate
and for its use, which must comply with Section 4 and with applicable law.

## 7. Termination

Your rights under this License terminate automatically if You fail to comply with it. They are reinstated if You cure
the violation within 30 days of becoming aware of it, unless Q-P1NG has notified You of the termination in writing
before then.

## 8. Disclaimer of warranty

THE BUNDLES ARE PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING WARRANTIES OF
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE, TITLE AND NON-INFRINGEMENT. You are solely responsible for determining
whether the Bundles and their outputs are appropriate for Your use.

## 9. Limitation of liability

TO THE EXTENT PERMITTED BY APPLICABLE LAW, IN NO EVENT SHALL Q-P1NG BE LIABLE FOR ANY DAMAGES, INCLUDING DIRECT,
INDIRECT, SPECIAL, INCIDENTAL OR CONSEQUENTIAL DAMAGES, ARISING FROM THIS LICENSE OR FROM THE USE OF THE BUNDLES OR
THEIR OUTPUTS, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGES.

## 10. Governing law

This License is governed by the laws of Italy.
