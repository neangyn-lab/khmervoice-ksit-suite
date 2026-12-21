# KhmerVoice AI Suite (KSIT)

Meeting Voice-to-Text (4–5+ hours), Long Audio Upload, AI Meeting Minutes, Telegram Auto-Send, and Floating Live Subtitles for **Khmer (Primary), English, Chinese, Japanese, Korean, and all ASEAN languages** (`th`, `vi`, `lo`, `my`, `id`, `ms`, `tl`).

---

## Download & Update Android APK

- **Latest APK (Direct Download / Update):**
  [Download KhmerVoiceAISuite.apk (Latest Release)](https://github.com/neangyn-lab/khmervoice-ksit-suite/releases/latest/download/KhmerVoiceAISuite.apk)
- **All Releases & Changelogs:**
  [GitHub Releases](https://github.com/neangyn-lab/khmervoice-ksit-suite/releases)
- **Automated Cloud Builds (CI):**
  [GitHub Actions](https://github.com/neangyn-lab/khmervoice-ksit-suite/actions)

> **In-App Auto-Update:** The Android app checks GitHub Releases & `/api/app-version` on launch and prompts you to download and install new updates directly inside the app via `FileProvider`.

---

## Live Web App

- **Production Web App (Vercel):** [https://khmervoice-ksit-suite.vercel.app](https://khmervoice-ksit-suite.vercel.app)
- **Version Check API:** [https://khmervoice-ksit-suite.vercel.app/api/app-version](https://khmervoice-ksit-suite.vercel.app/api/app-version)

---

## Repository Structure

```text
khmervoice-ai-suite/
├── web/                # Standalone Web App + Vercel /api/app-version + Whisper WASM Worker
├── local-engine/       # Optional PC Local Server (FastAPI + faster-whisper + Silero VAD)
├── android-app/        # Native Android Kotlin App (WebView + Overlay + ML Kit + OTA Updater)
├── assets/logo.png     # Official app logo
├── supabase_schema.sql # Idempotent Supabase schema (meetings + app_releases)
└── .github/workflows/  # Auto-builds & releases KhmerVoiceAISuite.apk on push to main
```

---

## 3 Processing Modes

1. **Mode A — Online Cloud (Gemini 2.5 Flash):** Best accuracy for mixed Khmer/English/Chinese/ASEAN meetings. Enter your `GEMINI_API_KEY` in **Settings**.
2. **Mode B — PC Local Server (`local-engine/server.py`):**
   ```bash
   pip install -r local-engine/requirements.txt
   python local-engine/server.py
   ```
   On Android, set the Mode B URL to your PC's LAN IP (e.g. `http://192.168.1.x:8000`) and tap **Test**.
3. **Mode C — On-Device Offline:** Live microphone uses Android `SpeechRecognizer` (`EXTRA_PREFER_OFFLINE`) / Web Speech API; uploaded files use `@huggingface/transformers` (`Xenova/whisper-tiny` WASM Worker) decoding the full audio file header to 16 kHz mono PCM before slicing into 30 s windows.

## Troubleshooting / Diagnostic Logs

Tap the **Terminal icon (`>_`)** in the top-right header of the Web App or Android APK to inspect and **Copy Logs** (captures upload decode errors, Mode B/C errors, ML Kit language pack progress, and Android `SpeechRecognizer` error codes).
