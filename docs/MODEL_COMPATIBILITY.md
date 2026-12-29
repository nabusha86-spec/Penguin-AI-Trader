# Tencent Penguin-VL-2B compatibility assessment

**2026-12-29 update:** the app now vendors the third-party C++ GGML
implementation (`chatllm.cpp`) with explicit Penguin-VL-2B support, builds
an `arm64-v8a` JNI runtime and downloads the exact q8 artifact locally.
The host C API was validated with a real image. No Infinix NOTE 30
on-device benchmark exists yet. See
[Penguin-VL-2B Android technical report](PENGUIN_VL_ANDROID_TECHNICAL_REPORT.md).

## Status

**Native runtime integrated; on-device acceptance pending.** The APK contains
the `arm64-v8a` chatllm.cpp/JNI runtime and real-image C API path. The final
Infinix NOTE 30/Helio G99 memory, latency and thermal benchmark is still
pending. The official BF16 checkpoint is about 4.04 GiB; this deployment uses
a third-party q8 chatllm.cpp artifact rather than an official Tencent Android
package.

## Published model facts

The official model card identifies `tencent/Penguin-VL-2B` as a 2B-parameter
vision-language model using a Qwen3-1.7B language backbone, an LLM-initialized
vision encoder, a projector, and custom Transformers code. The public weights are
published in BF16. The model card documents Python/PyTorch inference with
Transformers and `trust_remote_code=True`.

The model card does not document Android support, an Android package, a supported
mobile inference runtime, or Helio G99 benchmarks.

## Technical questions

### Can Penguin-VL-2B be converted for Android?

Conversion is **not yet proven**. A production path would need to preserve the
vision encoder, projector, autoregressive language backbone, processor, tokenization,
and required custom operations. Possible export targets include ONNX or ncnn, but
export must be validated against the model's exact architecture and numerical output.
The existence of third-party ncnn repositories is not sufficient evidence:
they have no usable model card or Android benchmark in the public pages reviewed.

Required evidence: reproducible export, operator list, numerical parity checks,
license/weight provenance, and an Android test of the exact exported artifacts.

### Does a mobile inference engine support the architecture?

**Not established.** The official model is documented for PyTorch/Transformers,
not for Android NNAPI, MediaPipe, TensorRT-Lite, ONNX Runtime Mobile, or ncnn.
An engine cannot be selected until all required operators and tensor layouts are
supported and the complete multimodal graph can execute.

NNAPI compatibility alone is insufficient: unsupported operations may fall back to
CPU, and the engine must support the processor and autoregressive generation loop.

### Can quantization reduce RAM?

Likely, but **not yet measured**. BF16 weights alone are approximately 4 GB before
runtime buffers, activations, KV cache, processor state, and application memory.
Weight-only INT4 or INT8 may reduce the storage and weight-memory component, but
quantization format, quality, operator support, and runtime overhead must be tested.
Quantizing only the language backbone may leave the vision path or unsupported
custom operations in a high-precision format.

Required evidence: exact artifacts and measured peak resident memory for each
quantization level on the target device.

### Can it run on Helio G99 with 8 GB physical RAM?

**No conclusion can be made without testing.** The Helio G99 is a mobile CPU/GPU
platform and 8 GB physical RAM does not mean 8 GB is available to one Android
app. Android memory limits, system services, native allocations, graphics buffers,
the model runtime, and KV-cache growth all compete for memory. A public dedicated
AI accelerator for this SoC is not a substitute for a tested Penguin-VL runtime.

The 2B BF16 model is roughly 4 GB in weights alone, so a BF16 Android deployment
is a high-risk fit without a device benchmark. A 4-bit or 8-bit artifact may be
more plausible, but plausible is not proven.

### Expected speed and memory limits

No credible Android latency can be estimated from desktop or cloud benchmarks.
The final performance envelope depends on CPU architecture, Vulkan/NPU support,
quantization, image resolution, token budget, context length, runtime threading,
thermal throttling, and allocator behavior.

Until a device test exists, the only safe limits are:

- no production latency or throughput claim;
- no claim that 8 GB is sufficient;
- no claim that BF16 or INT4 is supported;
- no claim that the model is usable in the background or in a floating overlay;
- peak memory must be measured with Android Studio Profiler or equivalent tools;
- speed must be measured over repeated real captures on the target device.

## Required acceptance tests

1. Obtain or reproducibly generate the exact Android model artifact.
2. Verify weights, license, processor, tokenizer, and custom operators.
3. Run image preprocessing and a fixed chart prompt.
4. Compare output and numerical error against reference Transformers inference.
5. Measure cold start, warm latency, tokens/second, peak PSS/RSS, native heap,
   GPU/CPU usage, and thermal behavior on Helio G99.
6. Test at least 1 GB, 2 GB, and 4 GB memory-constrained process configurations
   where supported; report Android/app process limits rather than only device RAM.
7. Repeat with BF16, INT8, and INT4 candidates if the architecture and runtime
   support them.
8. Do not enable production inference until all checks pass and an audited
   model/analysis contract is implemented.

## Sources consulted

- Official model card: https://huggingface.co/tencent/Penguin-VL-2B
- Official project: https://github.com/tencent-ailab/Penguin-VL
- Android 14 platform: https://developer.android.com/about/versions/14

Source pages are informational; they do not constitute a Helio G99 test.
