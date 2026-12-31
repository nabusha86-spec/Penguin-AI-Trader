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
| `image` | Verified crop, resize, and bitmap preparation |
| `analysis` | Local TITAN ENGINE candle detection and technical analysis |
| `statistics` | Local signal history and aggregate statistics |

## Current state

The UI entry screen, DataStore settings, local history, statistics data,
foreground service, floating overlay, MediaProjection lifecycle, manual region
selection, real PNG frame capture, and frame retention limits are implemented.
TITAN ENGINE performs local bitmap analysis of the captured sequence.

## Data flow planned for a verified implementation

1. The user explicitly starts MediaProjection capture.
2. The user selects a chart region.
3. `capture` provides the selected screen content to `image`.
4. `image` validates and prepares bitmap input.
5. `analysis` detects candle bodies and shadows, tracks the sequence, measures
   trend and levels, and produces an auditable BUY/SELL estimate.
7. `statistics` stores only real, auditable results.

No cloud AI service, paid API, automatic trading, or automatic control of another
application is included.
