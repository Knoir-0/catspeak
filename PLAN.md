# CatSpeak — Native Android Project Plan

## 1. Goal
Build **CatSpeak**, a **100% local, offline native Android app (Kotlin + Jetpack Compose)** that records or imports your cat's meows, learns *your* cat's personal vocalization patterns on-device, and translates them into expressive natural-language phrases with intent and confidence.

Because cats don't share a universal spoken language—each cat develops a semi-consistent dialect with its own human—CatSpeak uses an **on-device human-in-the-loop** approach:
1. **Day 1 (Cold Start):** Analyzes acoustic prosody (pitch contour, duration, urgency/energy, trill/chirp modulation, spectral brightness) to give an immediate baseline translation.
2. **Personalized Learning:** Every time you confirm or correct a translation—or import pre-recorded audio files—the clip is saved to your cat's personal dataset. An on-device classifier trained on acoustic + MFCC feature vectors (with optional TFLite audio embeddings later) learns your cat's specific dialect in milliseconds.

---

## 2. Core User Flows

### A. Translate (Home Tab)
- Large **Tap to Record** button with live animated mic level / waveform visualizer (`AudioRecord`, 16 kHz mono PCM WAV).
- **Import Audio File** button (`OpenDocument` picker supporting `.wav`, `.m4a`, `.mp3`, `.ogg`) so you can test or batch-add recordings anytime.
- Displays:
  - **Translation Card:** Expressive natural-language phrase tailored to your cat's personality mode (e.g., *"The bowl is half empty. This is unacceptable."*).
  - **Intent & Confidence:** e.g., `Hungry · 84%` (or `Unsure — teach me!` when confidence is low).
  - **Acoustic Breakdown:** Pitch (Hz & rising/falling contour), duration, urgency/energy, trill/chirp indicator.
  - **1-Tap Feedback:** **"Spot on"** or **"Actually, they wanted…"** (quick intent chips) → saves the labeled clip and updates your personal dataset.

### B. Library & Train (Dataset Tab)
- Browse all recorded and imported clips filtered by intent:
  - **7 Default Intents:** `Hungry`, `Door`, `Attention`, `Play`, `Annoyed`, `Greeting`, `Curious`
  - **Custom Intents:** Add your own (e.g., `Treats`, `Balcony`, `Bedtime`).
- Play back audio, re-label, or delete noisy clips.
- Progress indicator per intent (e.g., *4/10 clips collected*).
- **"Retrain Model"** card showing dataset stats and **leave-one-out cross-validation (LOOCV) accuracy** so you can watch CatSpeak improve as you add clips.

### C. Cat Profile & Settings (Profile Tab)
- Cat's name and custom intent management.
- **Translation Personality:** *Dramatic*, *Polite*, *Gremlin*, or *Literal / Scientific*.
- **100% Offline Guarantee:** Zero network permissions or cloud calls—all audio, features, and models stay on-device.

---

## 3. Architecture & Tech Stack

```text
CatSpeak (Native Android — Kotlin + Jetpack Compose + Material 3)
  ├── ui/
  │   ├── translate/     (Record button, live waveform, file import, result + 1-tap feedback)
  │   ├── library/       (Clip list, audio playback, intent filter, retrain & accuracy card)
  │   └── profile/       (Cat name, personality selector, custom intents)
  ├── audio/
  │   ├── WavRecorder    (AudioRecord 16 kHz mono PCM -> WAV + live RMS amplitude Flow)
  │   ├── AudioImporter  (MediaExtractor + MediaCodec -> 16 kHz mono WAV normalization)
  │   └── ClipPlayer     (MediaPlayer / AudioTrack playback with progress)
  ├── ml/
  │   ├── AudioAnalyzer  (Silence trim, FFT, pitch contour, ZCR, trill detection, 13 MFCCs)
  │   ├── BaselineEngine (Day-1 prosody heuristic classifier)
  │   ├── PersonalModel  (On-device standardized cosine k-NN / prototype + softmax classifier + LOOCV)
  │   └── PhrasingEngine (Intent + acoustic traits + time-of-day + personality -> cat speech)
  └── data/
      ├── Room DB        (MeowClipEntity, IntentCategoryEntity)
      └── DataStore      (Cat name, personality mode, model metadata)
```

### Key Technical Choices
- **Language & UI:** Kotlin, Jetpack Compose, Material 3, Navigation Compose, Coroutines / StateFlow.
- **Persistence:** Room (SQLite) + Preferences DataStore; normalized 16 kHz mono WAV clips stored in `context.filesDir/clips/`.
- **Zero External Codecs:** Uses Android's built-in `AudioRecord` and `MediaExtractor`/`MediaCodec` to normalize any imported audio format to 16 kHz mono WAV cleanly on-device.
- **Fast On-Device ML:** Pure Kotlin DSP (FFT, pitch tracking, MFCCs + prosody = ~36-dim feature vector) + lightweight on-device classifier that trains in <50 ms on hundreds of clips.

---

## 4. Phased Roadmap

### Phase 1: MVP — Scaffold, Record/Import, Baseline Translate & Library
- [x] Scaffold native Android project with `android create` (Kotlin + Jetpack Compose + Material 3).
- [x] Set up SQLite persistence + SharedPreferences + 7 default intents (`Hungry`, `Door`, `Attention`, `Play`, `Annoyed`, `Greeting`, `Curious`).
- [x] Implement `WavRecorder` (16 kHz mono PCM with live amplitude meter) and `AudioImporter` (import `.wav`/`.m4a`/`.mp3` via system picker).
- [x] Build pure-Kotlin `AudioAnalyzer` (silence trimming, pitch contour, duration, energy, spectral centroid, trill/chirp detection, MFCCs).
- [x] Build Day-1 `BaselineEngine` + offline `PhrasingEngine` (4 personality modes).
- [x] Build the 3-tab Compose UI (**Translate**, **Library**, **Profile**) with clip playback and 1-tap intent feedback.
- [x] Build, install, and verify on the Android Emulator.

### Phase 2: Personalized On-Device Learning Loop
- [x] Implement on-device `PersonalClassifier` (z-score standardization + hybrid cosine k-NN & prototype classifier).
- [x] Add automatic + manual **Retrain Model** with leave-one-out cross-validation (LOOCV) accuracy reporting.
- [x] Blend/switch smoothly from Day-1 baseline to personalized predictions once ≥2 intents have labeled clips.
- [x] Add unit tests for DSP feature extraction, classifier training, and LOOCV accuracy.

### Phase 3: Polish & Real-World Usability
- [ ] Add custom intent creation/editing and clip deletion/re-labeling.
- [ ] Add waveform thumbnail / acoustic summary visualization on clip cards.
- [ ] Add "Meow Log" time-of-day context (e.g., morning/dinner-time awareness in phrasing).
- [ ] Refine animations, empty states, and microphone permission UX.

### Phase 4: Stretch Ideas (Optional)
- [ ] Optional bundled TFLite audio embedding model (e.g., YAMNet) fused with MFCC/prosody features for higher accuracy.
- [ ] Optional export/import of your cat's dataset (`.zip` of WAVs + labels JSON) for backup.
- [ ] Hands-free "ambient listen" mode with automatic meow trigger.

---

## 5. Locked-In Decisions
1. **Native Android (Kotlin + Jetpack Compose):** Best performance, direct `AudioRecord` / `MediaCodec` access, runs smoothly in the Android Emulator and on physical Android phones.
2. **100% Local / Offline:** Zero cloud APIs or network calls; all audio, DSP, ML, and phrasing run on-device.
3. **Record + File Import:** Full mic recording plus system file picker import so you can test in the emulator now and drop in real cat recordings later.
4. **7 Default Intents:** `Hungry`, `Door`, `Attention`, `Play`, `Annoyed`, `Greeting`, `Curious` (plus custom intents).
