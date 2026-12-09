# NOTICE — Q-Dream models by Q-P1NG

The Bundles in this repository are distributed under the Q-P1NG Q-Dream Model License (`LICENSE.md`) and contain or are
derived from the following works, each under its own license. Copies of these licenses are in `licenses/`.

## Checkpoints

<!-- checkpoints -->
| Model | Author | License | Source | SHA-256 of the file used |
| --- | --- | --- | --- | --- |
| CyberRealistic Final | Cyberdelia | CreativeML OpenRAIL-M | https://huggingface.co/cyberdelia/CyberRealistic — `CyberRealistic_FINAL_FP16.safetensors` | `2209c07b331a06cb28cf7c830ec758ae5b49eb97fab21f5de6b18c7be8b41554` |
| DreamShaper 8 LCM | Lykon | CreativeML OpenRAIL-M | https://huggingface.co/Lykon/dreamshaper-8-lcm — `DreamShaper8_LCM.safetensors` | `a4f3e1526c5dc4fcbe342f5c410d83ae202c7a415fcefcbb92e0f93fcd0a87c3` |
| Realistic Vision V6.0 B1 | SG161222 | CreativeML OpenRAIL-M | https://huggingface.co/SG161222/Realistic_Vision_V6.0_B1_noVAE — `Realistic_Vision_V6.0_NV_B1_fp16.safetensors` | `c48bfd159cd7a6507b128685e963c398fa72399cefafaf603781df50ce836cc7` |
<!-- /checkpoints -->

## Other components

| Component | Author | License | Source (SHA-256 of the file used) |
| --- | --- | --- | --- |
| LCM-LoRA for Stable Diffusion 1.5 | latent-consistency | CreativeML Open RAIL++-M | https://huggingface.co/latent-consistency/lcm-lora-sdv1-5 — `pytorch_lora_weights.safetensors` (`8f90d840e075ff588a58e22c6586e2ae9a6f7922996ee6649a7f01072333afe4`) |
| Stable Diffusion 1.5 (architecture and weights from which the models above derive) | CompVis, Runway, Stability AI | CreativeML Open RAIL-M | https://github.com/CompVis/stable-diffusion |
| TAESD (Tiny AutoEncoder for Stable Diffusion) | Ollin Boer Bohan | MIT | https://huggingface.co/madebyollin/taesd — `diffusion_pytorch_model.safetensors` (`db169d69145ec4ff064e49d99c95fa05d3eb04ee453de35824a6d0f325513549`) |
| CLIP BPE tokenizer (vocabulary and merges) | OpenAI | MIT | https://github.com/openai/CLIP |

## Modifications made by Q-P1NG

- Export of the text encoder, UNet, VAE decoder and TAESD decoder to ONNX; token embedding table quantized to int8 per
  row.
- Checkpoints that are not LCM-distilled (all except DreamShaper 8 LCM): LCM-LoRA fused into the UNet.
- CPU bundles: conversion to MNN with int8 weights (UNet block-wise asymmetric, text encoder channel-wise), fp16 VAE and
  TAESD decoders.
- CPU bundles, since 2026-11-17: the UNet exported with four more inputs (`adapter0`..`adapter3`) that
  take a T2I-Adapter's features (TencentARC, Apache-2.0, in the separate `adapter-*-sd15` folders), added
  inside its down blocks as diffusers does; fed zeros, it gives the UNet exported before, bit for bit.
- NPU bundles: UNet quantized to w8a16 (int8 weights, int16 activations) with calibration on real LCM sampling
  trajectories and compiled to Qualcomm QNN context binaries per Hexagon generation (v73, v75, v79, v81) with Qualcomm
  AI Hub (QAIRT 2.50); TAESD decoder compiled for the same chips.
- Q-Dream bundle manifest (`bundle.json`) with provenance, file sizes and SHA-256.

The Qualcomm QNN runtime libraries needed by the NPU bundles are not part of this repository; they ship with the
applications that use them, under Qualcomm's license.
