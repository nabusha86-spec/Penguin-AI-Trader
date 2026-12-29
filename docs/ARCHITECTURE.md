# Architecture

The repository is a Gradle multi-module Android project targeting Android 14 (API 34)
and newer. The application module contains the Android entry point and Compose host.
The feature boundaries are separate modules:

| Module | Responsibility |
| --- | --- |
| `app` | Application manifest, process entry point, and module composition |
| `ui` | Material 3 interface and user interaction |
| `overlay` | Floating-window lifecycle and user-granted overlay behavior |
| `capture` | Explicit MediaProjection consent, capture, and chart-region selection |
| `image` | Verified crop, resize, normalization, and model-input preparation |
| `ai` | The Tencent Penguin-VL-2B-only engine contract and runtime adapter |
| `analysis` | Typed conversion and validation of model output |
| `statistics` | Local signal history and aggregate statistics |

## Current state

The UI entry screen, DataStore settings, local history, statistics data,
foreground service, floating overlay, MediaProjection lifecycle, manual region
selection, real PNG frame capture, and frame retention limits are implemented.
Local AI analysis is intentionally absent. The analysis module returns an
explicit `NOT_CONFIGURED` state and never produces fake signals.

## Data flow planned for a verified implementation

1. The user explicitly starts MediaProjection capture.
2. The user selects a chart region.
3. `capture` provides the selected screen content to `image`.
4. `image` validates and prepares model input.
5. `ai` runs Tencent Penguin-VL-2B through a verified Android runtime.
6. `analysis` validates the model response and produces a typed result.
7. `statistics` stores only real, auditable results.

No cloud AI service, paid API, automatic trading, or automatic control of another
application is included.
