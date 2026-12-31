# TITAN ENGINE

TITAN ENGINE is the local trading-chart analysis build of the existing
`com.penguinaitrader` Android application.

## Features

- real MediaProjection chart capture;
- user-selectable 5, 10, 15, or 20 second scans;
- 5, 10, or 20 sequential screenshots;
- local Japanese-candle detection;
- body and upper/lower shadow measurement;
- support and resistance estimation;
- uptrend, downtrend, and sideways detection;
- rollback, reversal, engulfing, hammer, and pin-bar signals;
- duplicate-candle prevention across a frame sequence;
- deterministic BUY/SELL percentages and a technical explanation;
- local processing with no paid API or user API key.

The old Penguin-VL model, its native runtime, model downloader, and Penguin AI
modules are not included.

## Build

```bash
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ./gradlew test assembleRelease
```

The release APK is written to:

```text
app/build/outputs/apk/release/app-release.apk
```

The release signing configuration uses the existing Android debug keystore
certificate that matches the previous v0.1.6.2 APK.

## Modules

- `app` - application entry point;
- `ui` - Compose interface and foreground service;
- `overlay` - floating chart controls;
- `capture` - MediaProjection and chart-region capture;
- `image` - image preparation boundary;
- `analysis` - TITAN ENGINE computer-vision and technical-analysis logic;
- `statistics` - local scan statistics.
