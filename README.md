# Penguin AI Trader

Penguin AI Trader is an Android application foundation for manual visual analysis
of trading charts with **Tencent Penguin-VL-2B only**.

## Project status

This repository currently contains:

- an Android 14+ (API 34+) Kotlin project;
- a Material 3 Compose entry screen;
- separate Gradle modules for UI, overlay, capture, image, AI, analysis, and
  statistics;
- persistent DataStore settings, local scan history, frame retention limits,
  statistics, and an explicit not-configured analysis contract;
- Android MediaProjection foreground service and floating overlay;
- a GitHub Actions workflow that builds a debug APK on pushes to `main`;
- architecture and model-compatibility documentation.

The app performs real screen capture and PNG frame saving after Android
permissions are granted. It also runs Tencent Penguin-VL-2B locally through
`chatllm.cpp` for chart-frame analysis. Signals are emitted only after a real
model response is validated as `BUY` or `SELL` with a 0-100 confidence value.
There is no imitation of a neural network and no random BUY/SELL output.

## Model status

The app vendors `chatllm.cpp` and builds its `arm64-v8a` JNI runtime for
Tencent Penguin-VL-2B. The full 2,308,878,176-byte q8 chatllm.cpp artifact is
downloaded locally, verified by size and SHA-256, and stored in app-private
storage. The exact SHA-256 is
`a31e15ebb42f6da740e898ea613274d5d68ce04f637d25c2cdbdbed6c3d166f5`.

The artifact is a third-party quantized chatllm.cpp release, not an official
Tencent Android package. The native runtime and real-image C API path were
tested with the artifact on the build host. A connected Infinix NOTE 30 was
not available for final on-device memory and latency acceptance testing.
See [Model compatibility](docs/MODEL_COMPATIBILITY.md) and
[Android technical report](docs/PENGUIN_VL_ANDROID_TECHNICAL_REPORT.md).

## Requirements

- Android 14 or newer (API 34+);
- JDK 17;
- Android SDK 35;
- Gradle wrapper included in the repository.

## Build

```bash
./gradlew assembleDebug
```

The APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

## Modules

- `app` - application entry point;
- `ui` - Material 3 interface;
- `overlay` - floating-window boundary;
- `capture` - MediaProjection and region-selection boundary;
- `image` - image preparation boundary;
- `ai` - Tencent Penguin-VL-2B engine boundary;
- `analysis` - result parsing and validation boundary;
- `statistics` - local signal statistics boundary.

See [Architecture](docs/ARCHITECTURE.md).

## Safety and scope

- no paid or cloud AI API;
- no model replacement;
- no automatic trading or automatic button presses;
- no random or synthetic signals;
- no inference claim without real Android device tests.

## Verification

The debug APK builds with the `arm64-v8a` chatllm.cpp runtime, and unit tests
cover response parsing and rejection of malformed or out-of-range model output.
Physical MediaProjection, overlay, foreground service, model startup, memory,
and latency still require testing on an Android 14+ Infinix NOTE 30.
See [Testing](docs/TESTING.md).
