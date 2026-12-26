# CatSpeak

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

**CatSpeak** is a 100% local, offline native Android app (Kotlin + Jetpack Compose) that records or imports your cat's meows, learns your cat's personal vocalization patterns on-device, and translates them into expressive natural-language phrases.

## Features

- **Record or Import Audio:** Capture 16 kHz mono PCM recordings with a live mic visualizer, or import `.wav`, `.m4a`, `.mp3`, and `.ogg` clips.
- **Day-1 Prosody Baseline:** Immediate translation using pure-Kotlin acoustic analysis (pitch contour, duration, urgency/energy, spectral brightness, and trill/chirp modulation).
- **On-Device Personal Learning:** Confirm or correct predictions with 1-tap feedback to train a personalized classifier on your cat's dialect, complete with leave-one-out cross-validation (LOOCV) accuracy tracking.
- **Custom Intents & Personalities:** Starts with 7 default intents (`Hungry`, `Door`, `Attention`, `Play`, `Annoyed`, `Greeting`, `Curious`) and 4 phrasing personalities (*Dramatic*, *Polite*, *Gremlin*, *Literal*).
- **100% Offline:** No network permissions, cloud APIs, or external telemetry—all audio and models stay on your device.

## Tech Stack

- **Android:** Kotlin, Jetpack Compose, Material 3, Navigation 3 (`minSdk 24`, `targetSdk 36`)
- **Audio & ML:** Android `AudioRecord` / `MediaCodec` + pure-Kotlin DSP (FFT, pitch tracking, MFCCs) and on-device classifier

## Getting Started

With [mise](https://mise.jdx.dev/):

```bash
mise install
mise run build     # Build debug APK
mise run test      # Run local unit tests
mise run install   # Install on connected device / emulator
mise run run       # Install and launch on connected device / emulator
```

Or directly with the Gradle wrapper:

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

See [PLAN.md](PLAN.md) for the full architecture and roadmap.

## License

CatSpeak is licensed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE) for details.
