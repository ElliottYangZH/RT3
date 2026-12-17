# RT3

Live offline captions and timestamped multilingual notes for Android.

RT3 is a fork of the archived [InstantVoiceTranslate](https://github.com/IliyaBrook/InstantVoiceTranslate)
(MIT licence), rebuilt around one job: reliable in-person captions on the phone microphone or a verified
headset microphone, fully offline.

## What it does

- **Live captions (`Live + translated`)** — revisable draft text while the speaker is still talking, replaced
  in place by one finalized original per phrase. Streaming Zipformer ASR via Sherpa-ONNX on-device.
- **Phrase-only mode (`Phrase only`)** — Silero VAD plus SenseVoice INT8 with per-segment language detection
  across `en`, `zh`, `yue`, `ja`, `ko`. Never shows drafts.
- **Verified microphone routing** — explicit Phone / Headset input modes. The active `AudioRecord` route is
  verified before any audio reaches ASR; audio is withheld while the route is unknown or mismatched; lost routes
  show `Retry headset` / `Switch to phone microphone` and are never switched silently. Requires Android 12+
  (API 31) for Bluetooth headset routing.
- **Offline translation** — ML Kit on-device translation with explicit per-language provisioning in Settings,
  a bounded cache of active language pairs, and explicit outcomes: `Pending`, `Model not installed`,
  `Unsupported source`, `(Same as target language)`.
- **Timestamped multilingual notes** — opt-in `Save transcript` retention in append-only JSONL, frozen snapshot
  export as UTF-8 Markdown or plain text, `Save file…` through the system document picker, `Share file…` through
  the Sharesheet with a scoped FileProvider.
- **Continuous sessions** — one session ID and timeline through screen lock, app switching and microphone
  handoffs; missed audio is recorded as a timestamped capture gap.
- **UI** — Material 3 with dynamic colour on Android 12+, dark mode, English and Russian.

## Status

Phases 0–4 of the project specification are implemented and build-verified (89 unit tests, 0 failures).
**Physical device verification is outstanding** for every phase (routing, live partials, SenseVoice, ML Kit
provisioning, file export and cross-device opening).

Known limits: ML Kit attribution is not yet shown in the app; NLLB and `onnxruntime-android` are still packaged
but unused; no ABI filter is applied (debug APK ~151 MB with four ABIs); the online `FreeTranslator` remains for
backward compatibility and is outside the offline MVP path.

## Requirements

- JDK 17 or 21
- Android SDK 36 (compileSdk 36, targetSdk 36, minSdk 29)
- Device with API 29+ (API 31+ recommended, API 34+ preferred for verified headset routing)
- `app/libs/sherpa-onnx.aar` must be present (local dependency)

## Build & install

```powershell
$env:ANDROID_HOME = 'C:\Users\chung\AppData\Local\Android\Sdk'
cd D:\Github\RT3\InstantVoiceTranslate

.\gradlew.bat :app:assembleDebug        # debug APK
.\gradlew.bat :app:testDebugUnitTest    # unit tests
.\gradlew.bat :app:assembleRelease      # release APK (needs keystore.properties)
```

Debug package id: `com.elliottyangzh.rt3.debug`. Release builds need an untracked `keystore.properties`
(`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) in the project root.

## Models

All models are downloaded at runtime; nothing is committed to the repository.

| Model | Source | Size | Used for |
|---|---|---|---|
| Streaming Zipformer (en, ru, es, de, fr, zh, ko) | HuggingFace (see `ModelDownloader`) | 26–188 MB each | `Live + translated` |
| English punctuation (CNN-BiLSTM + bpe.vocab) | GitHub releases | small | English finalized text |
| `silero_vad.onnx` | k2-fsa/sherpa-onnx release `asr-models` | 643,854 B | Phrase boundaries in both modes |
| SenseVoice INT8 (`model.int8.onnx`, `tokens.txt`) | HuggingFace `sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17` | 239,233,841 B + 315,894 B | `Phrase only` |
| ML Kit language models | Google ML Kit (`com.google.mlkit:translate:17.0.3`) | per language | Offline translation (downloaded explicitly in Settings → Offline translation) |

The ASR models download automatically on the first session in a mode. ML Kit language models download only from
Settings → Offline translation, never on the live caption path.

## Supported languages

| Language | Streaming ASR | SenseVoice (Phrase only) | ML Kit translation |
|---|---|---|---|
| English (`en`) | yes | yes | yes |
| Chinese (`zh`, Simplified only) | yes | yes | yes |
| Cantonese (`yue`) | no | yes | no — optional best-effort `yue -> zh` pivot, off by default |
| Japanese (`ja`) | no | yes | yes |
| Korean (`ko`) | yes | yes | yes |
| Russian, Spanish, German, French | yes | no | yes |

ML Kit translation is strongest when English is one side of the pair; non-English pairs pivot through English.

## Architecture

```
UI (Compose) <-> ViewModels <-> TranslationUiState (StateFlow)
                                   ^
                           TranslationService (foreground)
                                   |
   AudioCaptureManager (mic / system audio, route verification, gaps, epochs)
                                   |
                        PhraseSegmenter  (Silero VAD owns boundaries and IDs)
                                   |
              +--------------------+--------------------+
              |                                         |
   SherpaOnnxRecognizer (streaming)          SenseVoiceRecognizer (phrase only)
              |                                         |
              +--------------------+--------------------+
                                   |
        MlKitTranslator (offline, pooled per language pair)  or  FreeTranslator (online)
                                   |
                     TtsEngine (optional) + TranscriptStore / Eporter
```

- **`service/TranslationService`** — foreground service orchestrating capture, segmentation, ASR, translation,
  retention and TTS. Serialises JNI work on a single-thread dispatcher, uses session generation tokens, and
  shuts down in order: stop capture, flush the segmenter, allow a bounded translation interval, release native
  objects.
- **`audio/AudioCaptureManager`** — 16 kHz mono PCM, 100 ms chunks; requests the input device on API 31+, verifies
  the actual `AudioRecord` route, withholds audio until it matches, records timestamped capture gaps and bumps a
  capture epoch on any input change.
- **`asr/PhraseSegmenter`** — the single owner of phrase boundaries and segment IDs over a `VadBackend`
  (`SherpaVadBackend`). Accumulates gaps into the timeline, flags forced endpoints, closes and rebases on input
  changes, flushes on Stop.
- **`asr/SherpaOnnxRecognizer`** — streaming Zipformer with endpointing disabled; one stream per segment;
  drafts coalesce, finals are returned synchronously.
- **`asr/SenseVoiceRecognizer`** — offline `OfflineRecognizer` with language `auto`, ITN on, `<|...|>` tags
  stripped; returns the result language ID.
- **`translation/MlKitTranslator`** — `TextTranslator` backed by ML Kit; `TranslatorCache` (4 pairs, lease-based,
  never closes an in-use translator); `MlKitModelManager` for readiness and provisioning.
- **`data/transcript/*`** — append-only JSONL events (schema v1), replay tolerant of a truncated tail.
- **`export/*`** — frozen snapshots, Markdown escaping, Markdown/plain-text exporters, timestamped filenames,
  temporary export files cleaned by age.
- **`data/TranslationUiState`** — typed `TranscriptSegment` list, capture gaps, route state, retention state;
  derived text views for compatibility.

## Project structure

```
app/src/main/java/com/elliottyangzh/rt3/
  MainActivity.kt, Rt3Application.kt
  asr/         CaptionMode, SegmentEvents, VadBackend, SherpaVadBackend, PhraseSegmenter,
               SpeechRecognizer, SherpaOnnxRecognizer, SenseVoiceRecognizer
  audio/       AudioCaptureManager, AudioDiagnostics, InputRoute, InputRouteController
  data/        TranslationUiState, SettingsRepository, ModelDownloader, DownloadUtils, TranscriptSegment
  data/transcript/  TranscriptEvent, TranscriptWriter, TranscriptReader, TranscriptStore
  di/          AppModule
  export/      TranscriptExporter, MarkdownEscaper, ExportFiles, ExportArtifact
  service/     TranslationService
  translation/ TextTranslator, FreeTranslator, MlKitTranslator, MlKitModelManager, TranslatorCache,
               TranslationLanguages, TranslationExceptions, Nllb* (legacy)
  tts/         TtsEngine
  ui/          screens (MainScreen, SettingsScreen), theme, utils, viewmodel
```

## Permissions

| Permission | Purpose |
|---|---|
| `RECORD_AUDIO` | Microphone capture |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION` | Foreground capture service |
| `POST_NOTIFICATIONS` | Capture notification with Stop / Pause |
| `MODIFY_AUDIO_SETTINGS` | Request and restore input routing |
| `BLUETOOTH_CONNECT` | Select a Bluetooth headset input |
| `INTERNET`, `ACCESS_NETWORK_STATE` | Model downloads and optional online translation |
| `WAKE_LOCK` | Keep capture alive with the screen off |

Retained transcripts are excluded from cloud backup and device transfer.

## Licence

MIT. Derived from [InstantVoiceTranslate](https://github.com/IliyaBrook/InstantVoiceTranslate) by Iliya Brook and
contributors; see `LICENSE`.
