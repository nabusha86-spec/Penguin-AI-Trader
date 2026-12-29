# Tencent Penguin-VL-2B: Android technical report

Date: 2026-12-29

## Result

The repository now contains a local `chatllm.cpp`/JNI runtime for
`tencent/Penguin-VL-2B` and an APK with an `arm64-v8a` native build. The exact
2,308,878,176-byte q8 chatllm.cpp artifact is downloaded locally and checked
against size and SHA-256 before use. The C API was successfully exercised
with the full model and a real PNG image on the build host.

Final on-device validation on Infinix NOTE 30 (MediaTek Helio G99, 8 GB RAM)
is still required: no phone was connected during this build. Device memory,
latency and thermal behavior remain measured values, not estimates.

## Official model facts

The official Hugging Face checkpoint
`https://huggingface.co/tencent/Penguin-VL-2B` is a custom Transformers
vision-language model:

- 2,167,941,120 parameters;
- official checkpoint: BF16, one `model.safetensors` file;
- official file size: 4,335,965,984 bytes (about 4.04 GiB);
- architecture: `PenguinVLQwen3ForCausalLM`;
- language backbone: Qwen3-1.7B configuration;
- 28 language layers, hidden size 2048, 16 attention heads, 8 KV heads;
- custom 28-layer vision encoder with hidden size 1024 and patch size 14;
- 2-layer GELU MLP projector;
- custom 2D-RoPE and bidirectional vision attention;
- custom processor, image processor, tokenizer, chat template and image
  token handling;
- official inference is Python/PyTorch/Transformers 4.51.3 with
  `trust_remote_code=True`;
- the official example uses CUDA and BF16; Flash Attention 2 is referenced
  by the project.

The official model license is Tencent's Penguin-VL license. The Hugging
Face metadata's `apache-2.0` tag is not the complete license text; the
official `LICENSE.txt` contains an additional territorial limitation
and must be reviewed before redistribution or APK bundling.

## Processor and tokenizer

The processor is not a standard Android image classifier pipeline. It
requires all of the following:

- RGB conversion;
- resize to a factor-of-14 patch grid;
- scale and normalization with mean/std `[0.5, 0.5, 0.5]`;
- flattening 14x14 patches;
- per-image `grid_sizes` and `merge_sizes`;
- Qwen2-compatible tokenizer and the Penguin chat template;
- special image token `<image>` (token ID 151669);
- model-specific prompt formatting and generation prompt;
- vision feature generation and insertion at image-token positions;
- autoregressive generation with a 151936-vocabulary language head.

The official processor also uses image/video libraries, NumPy, OpenCV,
PyTorch and custom code in the desktop reference path. These are not
automatically available or suitable for Android.

## Architecture compatibility

The official model's custom operations include:

- Conv2d patch embedding;
- custom bidirectional attention;
- custom 2D-RoPE;
- variable-resolution grid sizes;
- cumulative sequence lengths;
- GELU projector;
- dynamic image patch arrangement;
- model-specific multimodal token replacement;
- autoregressive KV-cache generation.

PyTorch Mobile or Transformers on Android alone does not provide a
verified path. The official model requires custom Python code and
operators that are not documented as supported in Android NNAPI,
TensorRT-Lite, MediaPipe, ONNX Runtime Mobile or ExecuTorch.

## Conversion and runtime options investigated

### Official ONNX/ncnn/ExecuTorch artifact

No official Android, ONNX, ncnn, GGUF, GGML or ExecuTorch artifact was
found. The official repository does not provide an Android export or
mobile benchmark.

### ONNX Runtime/ONNX export

No reproducible, complete ONNX export was found for the exact
architecture. Export would need to cover the custom vision encoder,
projector, token insertion and autoregressive decoder. Dynamic shapes,
custom attention and 2D-RoPE would require validation against reference
Transformers output.

### ncnn

No exact Penguin-VL-2B ncnn graph or tested Android implementation was
found. A generic ncnn/ONNX runtime is not enough; the complete
custom multimodal graph and generation loop are required.

### ExecuTorch

No verified ExecuTorch export or Android benchmark was found for this
model. ExecuTorch does not itself prove that custom 2D-RoPE, the vision
encoder and the complete decoder can execute with numerical parity.

### chatllm.cpp / GGML

`chatllm.cpp` is the only implementation found that explicitly names
Penguin-VL support and contains a Penguin vision implementation:

- exact model ID is listed for `tencent/Penguin-VL-2B`;
- C++ GGML implementation includes a custom Penguin vision transformer;
- a third-party quantized q8 file is listed at about 2.308 GB;
- the implementation has a complete C++ path for image loading,
  rescaling, normalization, vision inference and embedding generation.

This implementation is now integrated, with the following remaining limits:

- the 2.308 GB file is not an official Tencent release;
- the public download endpoint was not available at analysis time;
- the file's provenance, license and SHA-256 do not match a Tencent
  published artifact;
- the implementation itself contains compatibility compromises and
  TODOs, including a comment that the official 2D-RoPE implementation
  is reproduced as-is;
- no Helio G99 memory or speed benchmark exists;
- no numerical parity test against official Transformers output exists;
- no test of chart-trading prompts or BUY/SELL output validation exists.

The third-party q8 file must not be presented as an official Tencent
artifact. The Android runtime uses the upstream implementation, but
the artifact and implementation have not been numerically verified
against Tencent's BF16 Transformers checkpoint.

## Infinix NOTE 30 / Helio G99 constraints

MediaTek publishes:

- 2x Arm Cortex-A76 up to 2.2 GHz;
- 6x Arm Cortex-A55 up to 2.0 GHz;
- LPDDR4X;
- Mali-G57 MC2 GPU;
- no dedicated general-purpose NPU claim for this phone.

Therefore:

- CPU-only ARM64 execution is the only currently plausible path
  without an additional, tested accelerator backend;
- 8 GB physical RAM does not mean 8 GB is available to one app;
- Android app heap/native limits, system services, MediaProjection
  buffers, capture frames, the model runtime and KV cache compete for
  memory;
- a 2.308 GB quantized weight file can still require substantially
  more than 2.308 GB peak PSS/RSS because of runtime tensors,
  activations, KV cache and allocator overhead;
- forcing `armv8.5-a+fp16+i8mm` is not automatically safe for Helio G99;
  the build must use a supported ARM64 baseline and be tested on-device.

No defensible RAM, latency or tokens/second number can be calculated
from desktop results or the model's parameter count.

## Implemented path and remaining device evidence

1. The exact third-party chatllm.cpp q8 artifact is downloaded into
   app-private storage and verified by size and SHA-256.
2. The full custom processor, vision encoder, projector and generation
   path are provided by the vendored chatllm.cpp implementation.
3. The arm64-v8a native runtime is linked to Android through JNI.
4. Real captured PNG frames are passed to the C API as base64 image data.
5. Run fixed chart prompts and validate `BUY`/`SELL` plus confidence.
6. Compare output and numerical error against the official Python
   Transformers implementation if an exact reference environment is available.
7. Measure cold start, warm inference, tokens/second, PSS/RSS, native
    heap, Java heap, CPU usage and thermal throttling on Infinix NOTE 30.
8. Verify offline operation after model download and integrity checks.

## Minimum evidence required before enabling inference

The model state must not turn green until all of these exist:

- exact artifact name, size and SHA-256;
- on-device initialization success;
- successful test inference with a known real image;
- output parser rejects unknown or malformed model responses;
- measured PSS/RSS and native heap on the target device;
- measured latency on repeated real captures;
- no network request during analysis;
- no external image upload;
- a tested chart prompt that produces only a validated
  `BUY`/`SELL`/`ERROR` contract.

## Current repository state

The existing app retains its capture, selection, settings, overlay and
history modules. The analysis engine validates real model output and emits
no synthetic or random signal.

Model weights are not bundled in the APK. The app downloads the exact q8
artifact into app-private storage, verifies it and invokes the native runtime
with real PNG frames.
