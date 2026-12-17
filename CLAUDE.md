# CLAUDE.md

This file provides guidance when working with code in this repository.

## Project Overview

**RT3** — live offline captions and timestamped multilingual notes for Android. Fork of the archived
InstantVoiceTranslate, rebuilt around continuous microphone (phone or verified headset) capture, VAD-owned
phrase segmentation, Silero VAD + streaming Zipformer / SenseVoice ASR, ML Kit offline translation, and
opt-in timestamped transcript export.

Package: `com.elliottyangzh.rt3` (debug suffix `.debug`). App name: `RT3`.

## Build Commands

```powershell
$env:ANDROID_HOME = 'C:\Users\chung\AppData\Local\Android\Sdk'
./gradlew.bat :app:assembleDebug        # debug APK
./gradlew.bat :app:testDebugUnitTest    # unit tests
./gradlew.bat :app:assembleRelease      # release APK (requires keystore.properties)
./gradlew.bat clean                     # full clean
```

Release builds require `keystore.properties` in the project root (not committed); the release signingConfig is
only created when that file exists.

## Tech Stack

- **Language**: Kotlin (built-in AGP 9.1, Compose plugin 2.3.20), JVM 17
- **UI**: Jetpack Compose, Material 3 (Compose BOM 2026.03.01), Navigation Compose 2.9.7
- **DI**: Hilt 2.59.2 with KSP 2.3.6
- **Build**: AGP 9.1.1, Gradle 9.4.1
- **Storage**: DataStore Preferences; append-only JSONL for transcripts
- **ASR**: Sherpa-ONNX via local `app/libs/sherpa-onnx.aar`; Silero VAD + SenseVoice INT8 via the same AAR
- **Offline translation**: ML Kit `com.google.mlkit:translate:17.0.3` (+ `kotlinx-coroutines-play-services:1.10.2`)
- **Min SDK 29** (AudioPlaybackCapture); **Target/Compile SDK 36**
- Android 12+ (API 31) required for verified headset routing (`setCommunicationDevice`)

## Architecture

MVVM with a foreground service pipeline:

```
UI (Compose) <-> ViewModels <-> TranslationUiState (StateFlow)
                                    ^
                            TranslationService (foreground)
                                    |
   AudioCaptureManager (mic/system audio, route verification, gaps, epochs)
                                    |
                        PhraseSegmenter (Silero VAD owns boundaries + IDs)
                                    |
              +---------------------+---------------------+
              |                                           |
   SherpaOnnxRecognizer (streaming, no endpointing)   SenseVoiceRecognizer (phrase only)
              |                                           |
              +---------------------+---------------------+
                                    |
          MlKitTranslator (offline, cached per pair)  or  FreeTranslator (online)
                                    |
                TtsEngine (optional) / TranscriptStore / Export
```

### Key Architectural Details

- **TranslationUiState** (`data/TranslationUiState.kt`) — singleton shared by the service, ViewModels and UI.
  Source of truth is a typed `List<TranscriptSegment>` (session id, segment id, epoch, audio-derived offsets,
  draft vs finalized original, detected/configured/effective source language, target language, translation
  status and text, manual source override, fallback note). Text flows (`partialText`, `originalText`,
  `translatedText`) are derived views kept for compatibility.
- **TranslationService** (`service/TranslationService.kt`) — orchestrates capture, segmentation, ASR, translation,
  retention and TTS. Serialises JNI on a single-thread dispatcher (`Dispatchers.Default.limitedParallelism(1)`),
  uses session generation tokens to discard stale work, and shuts down in order: stop capture, flush the
  segmenter, bounded translation drain (2 s), release native objects.
- **AudioCaptureManager** — 16 kHz mono PCM_16BIT, 100 ms (1600 sample) chunks. On API 31+ requests the input
  device with `setCommunicationDevice`; verifies the active `AudioRecord` route by polling `getRoutedDevice()`
  per chunk plus a communication-device change listener; withholds audio and emits `CaptureGap`s while the route
  is unknown/mismatched; bumps `captureEpoch` on any input change.
- **PhraseSegmenter** (`asr/PhraseSegmenter.kt`) — the single owner of phrase boundaries and segment IDs. Push-based
  over `VadBackend` (`SherpaVadBackend`), unit-testable with a fake. `maxSpeechDuration = 12 s` forced endpoint;
  accumulates gap offsets into the timeline; `reset(epoch)` closes the open segment and rebases the VAD stream;
  `flush()` finalizes buffered speech on Stop.
- **SherpaOnnxRecognizer** — streaming Zipformer (`OnlineRecognizer`), `enableEndpoint = false`; creates a stream
  per segment; drafts emitted via `MutableSharedFlow(DROP_OLDEST)`; `onSegmentEnded` returns the final text
  (or null) synchronously. English punctuation via `OnlinePunctuation`.
- **SenseVoiceRecognizer** — `OfflineRecognizer` + `OfflineSenseVoiceModelConfig(language = "auto",
  useInverseTextNormalization = true)`, 4 threads. Strips `<|...|>` markers and returns the result `lang`.
  Never emits drafts.
- **MlKitTranslator** — `TextTranslator` implementation; `TranslatorCache` (4 pairs, lease-based, never closes an
  in-use translator); `MlKitModelManager` for per-language readiness and download/delete; no downloads on the
  caption path. `TranslationLanguages` holds Cantonese pivot rules (`yue -> zh`, off by default) and the
  same-language marker. Typed failures map to `UNSUPPORTED_SOURCE`, `MODEL_NOT_INSTALLED`, `FAILED`.
- **NLLB** (`NllbTranslator`, `NllbModelManager`, etc.) — legacy offline path, retained but no longer wired into
  the service or settings. Remove together with `onnxruntime-android` after device verification.
- **Transcript retention/export** — `data/transcript/TranscriptEvent` (JSONL schema v1: `session_start`,
  `segment_final`, `translation_result`, `capture_gap`, `session_end`), `TranscriptWriter` (flush + fsync per
  line), `TranscriptReader` (tolerates a truncated final record), `TranscriptStore` (`filesDir/transcripts`).
  `export/TranscriptExporter` builds frozen snapshots and Markdown/plain-text output; `MarkdownEscaper` prevents
  spoken text from breaking document structure; `ExportFiles` writes to `cacheDir/exports` (FileProvider scoped
  to `cache-path exports/`, cleaned after 24 h). Transcripts are excluded from backup and device transfer.
- **TtsEngine** — Channel-based queue, `isSpeaking` StateFlow for mic muting during speech.

### DI Structure

`di/AppModule.kt` binds `SpeechRecognizer` -> `SherpaOnnxRecognizer` and `TextTranslator` -> `FreeTranslator`.
Other singletons (`MlKitTranslator`, `MlKitModelManager`, `SherpaVadBackend`, `PhraseSegmenter` is created per
session, `TranscriptStore`, `ExportFiles`, `TranslationUiState`, `SettingsRepository`, `ModelDownloader`) use
`@Inject constructor`. `@AndroidEntryPoint` is on `MainActivity` and `TranslationService`.

### Navigation and UI

Two Compose routes: `"main"` (`MainScreen`) and `"settings"` (`SettingsScreen`).
Main screen: TopAppBar (app name + language pair, history and settings icons), status header (listening/paused,
route state, interruption, Retry/Switch), model status, setup card (Audio source, Microphone, Captions
selectors), per-segment transcript list with timestamps and status labels, draft card, export card, bottom
control bar (Pause/Resume, Save switch, Start/Stop), saved-transcripts `ModalBottomSheet`.
Theme: `Rt3Theme` — custom light/dark schemes with dynamic colour on Android 12+.

## Important Conventions

- Language codes use ISO 639-1: en, ru, es, de, fr, zh, ja, ko, pt, it, tr, ar, hi (Cantonese `yue` ASR only)
- Audio format: 16 kHz mono float PCM to ASR; capture in PCM_16BIT 1600-sample chunks
- JNI (VAD + recognizers) must run on the single-thread JNI dispatcher; release per-segment streams in `try/finally`
- `MAX_SPEECH_SECONDS = 12f` in `TranslationService`; VAD settings live in `SherpaVadBackend`
- Transcript text must never be written to logs
- Adding a streaming source language: add `LanguageModelConfig` in `ModelDownloader.LANGUAGE_MODELS` and the
  language list in `LanguageUtils`
- All new UI text goes into `res/values/strings.xml` and `res/values-ru/strings.xml`
- Debug builds use `.debug` applicationId suffix and `-debug` versionName suffix
- ONNX Runtime version MUST stay aligned with the copy bundled in `sherpa-onnx.aar` (1.17.1) while NLLB remains
