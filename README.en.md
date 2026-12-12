<p align="center">
  <img src="docs/media/aurora-banner.pl-en.webp" width="100%" alt="Aurora Lokalna — local-first AI assistant for Android">
</p>

[Polski](README.md#polski) · **English**

# Aurora Lokalna: Local AI Assistant for Android [PL/EN]

**[Current APK: Aurora Lokalna 0.20.5-ram-recheck](downloads/Aurora-Lokalna.apk)** · [SHA-256](downloads/Aurora-Lokalna.apk.sha256)

**Latest update:** safer switching between local engines. Aurora waits briefly for Android to reclaim RAM when switching from Tensor TPU to GGUF. The memory threshold is unchanged. The signed APK passed 590 automated tests and two direct Bolt → Qwen GGUF checks on a Pixel 11. Other ARM64 phones can still use GGUF or compatible APIs.

**From a chat request to a file you can open.** Aurora runs compatible AI models on your Android phone and gives them tools for documents, project files and multi-step tasks. Try a plain-language request instead of a slash command. Aurora can select available tools, show task progress and save an artifact you can inspect or export.

[Install](#install) · [Models and compatibility](#models-and-compatibility) · [Privacy and offline use](#privacy-and-offline-use)

## What you can do

| Ask for | What you can get |
| --- | --- |
| A PDF with a training plan and your exact figures | A locally saved document, ready to open. |
| A multi-step task with progress updates | A plan with its progress visible in chat. |
| An offer comparison that adds shipping once per shop | A reusable rule in Tool Factory that you can test with your own input. |
| A structured comparison you can revisit | A table, CSV export or a supported HTML artifact preview. |

<p align="center">
  <img src="docs/media/aurora-workflow.pl-en.png" width="100%" alt="Aurora workflow: request, tools and result">
</p>

- **Tool Factory and Artifact Studio:** create a rule from a description, test it on sample data, change the input and export another result.
- **Project files and memory:** keep relevant files and memory together within a project. You can turn memory off when you do not want saved information used.
- **Result checks:** Aurora checks measurable requirements when the format supports it. A check does not guarantee every factual claim made by a language model.
- **Web research on request:** search and use sources when needed. Web search and hosted APIs are optional for local chat.

## Models and compatibility

| Option | Requirements |
| --- | --- |
| **Local GGUF through llama.cpp** | ARM64 Android and a supported text Instruct GGUF file. Choose a model size and quantization that fit your phone. Neither a Pixel nor a TPU is required. |
| **Gemini Nano through AICore** | A supported phone with AICore and a compatible Gemini Nano variant. Availability varies by device. |
| **Custom TPU model** | A compatible package and device backend. A standard GGUF file does not run on the TPU automatically. |
| **OpenRouter or NanoGPT** | Internet access and your own provider API key. Requests you submit go to the selected provider. |

Some local workflows were tested on a Pixel 11. **Pixel 11 is not a requirement for Aurora.** GGUF speed depends on the phone, available memory and model quantization.

## Install

1. Open the [APK in the repository](downloads/Aurora-Lokalna.apk) and choose **Download raw file**.
2. Choose a supported local model or configure an API provider. Chat model weights are not bundled.
3. Try a document or chat request. To check offline operation, download the model first and then repeat your test without a network connection.

The app installs on ARM64 Android from API 26; individual model backends have their own requirements. Update with an APK signed using the same key. Do not uninstall a working version just to get around a signature mismatch.

## Privacy and offline use

Once a compatible local model is installed, supported chat and file workflows can work without a network connection. Downloading models, web search and explicit provider requests need internet access. Aurora does not silently send a local conversation to an external model. Review the provider's rules before submitting sensitive information.

## Build and report issues

Use JDK 21, Android SDK Platform 37 and the included Gradle Wrapper:

```bash
./gradlew :app:assembleRelease :app:testDebugUnitTest :app:lintVitalRelease
```

Include the Aurora version, phone, active backend, steps and expected result in bug reports. Use synthetic examples instead of private files and do not post API keys. Code: [Apache-2.0](LICENSE). Third-party components and data retain their own licenses.
