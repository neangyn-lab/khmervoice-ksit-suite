import os
import shutil
import subprocess
import tempfile
import wave
import numpy as np
import requests
from fastapi import FastAPI, UploadFile, File, Form, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from pydantic import BaseModel

try:
    from faster_whisper import WhisperModel
except ImportError:
    WhisperModel = None

app = FastAPI(title="KhmerVoice Local Engine")

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)

DEVICE = "cuda" if os.environ.get("USE_CUDA", "0") == "1" else "cpu"
COMPUTE_TYPE = "float16" if DEVICE == "cuda" else "int8"
MODEL_NAME = os.environ.get("WHISPER_MODEL", "large-v3-turbo")

# Supported languages: Khmer (primary), EN, ZH, JA, KO, and all ASEAN languages
SUPPORTED_LANGUAGES = [
    "mixed", "km", "en", "zh", "ja", "ko",
    "th", "vi", "lo", "my", "id", "ms", "tl"
]

# Supported models selectable from Web / Android UI
ALLOWED_MODELS = {
    "large-v3-turbo": "large-v3-turbo",
    "medium": "medium",
    "small": "small",
    "base": "base",
    "tiny": "tiny",
}

# Cache loaded models by name so switching models is seamless
_models: dict[str, object] = {}


def get_model(model_name: str | None = None):
    if WhisperModel is None:
        raise HTTPException(
            status_code=500,
            detail="faster-whisper is not installed. Run: pip install -r local-engine/requirements.txt"
        )
    resolved = ALLOWED_MODELS.get(model_name or MODEL_NAME, MODEL_NAME)
    if resolved not in _models:
        _models[resolved] = WhisperModel(resolved, device=DEVICE, compute_type=COMPUTE_TYPE)
    return _models[resolved], resolved


def _load_wav_as_float32(wav_path: str) -> tuple[np.ndarray, float]:
    """Reads a 16kHz mono PCM16 WAV directly into float32 numpy array (bypasses PyAV metadata_errors bug)."""
    with wave.open(wav_path, "rb") as wf:
        sr = wf.getframerate()
        n_frames = wf.getnframes()
        raw = wf.readframes(n_frames)
    audio = np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0
    duration = float(n_frames) / float(sr) if sr > 0 else 0.0
    return audio, duration


def _convert_to_wav_if_needed(src_path: str) -> tuple[str, bool]:
    """Converts non-WAV browser/mobile audio (.webm/.mp4/.m4a/.ogg/.mp3) to 16kHz mono WAV via ffmpeg when available."""
    ext = os.path.splitext(src_path)[1].lower()
    if ext == ".wav":
        return src_path, False
    ffmpeg_bin = shutil.which("ffmpeg")
    if not ffmpeg_bin:
        return src_path, False
    wav_path = src_path + ".converted.wav"
    proc = subprocess.run(
        [ffmpeg_bin, "-y", "-i", src_path, "-af", "dynaudnorm", "-ar", "16000", "-ac", "1", wav_path],
        capture_output=True,
        text=True,
    )
    if proc.returncode != 0 or not os.path.exists(wav_path):
        raise HTTPException(
            status_code=400,
            detail=f"Audio decode failed for {ext}: {proc.stderr.strip()[-300:]}"
        )
    return wav_path, True


@app.get("/")
def root():
    return {
        "ok": True,
        "status": "running",
        "service": "KhmerVoice Local Engine",
        "endpoints": {
            "health": "/health",
            "transcribe": "POST /transcribe",
            "telegram": "POST /send-telegram",
        },
        "faster_whisper_installed": WhisperModel is not None,
        "ffmpeg_available": shutil.which("ffmpeg") is not None,
    }


@app.get("/health")
def health():
    return {
        "ok": True,
        "status": "ok",
        "service": "KhmerVoice Local Engine",
        "model": MODEL_NAME,
        "device": DEVICE,
        "faster_whisper_installed": WhisperModel is not None,
        "ffmpeg_available": shutil.which("ffmpeg") is not None,
        "supported_languages": SUPPORTED_LANGUAGES,
    }


def _split_audio_with_ffmpeg(src_path: str, segment_sec: int = 120) -> tuple[list[str], str | None]:
    """Splits huge (e.g. 1GB / 5-hour) audio into lightweight 16kHz mono WAV chunks via ffmpeg."""
    ffmpeg_bin = shutil.which("ffmpeg")
    if not ffmpeg_bin:
        return [src_path], None
    chunk_dir = tempfile.mkdtemp(prefix="khmervoice_chunks_")
    pattern = os.path.join(chunk_dir, "chunk_%04d.wav")
    proc = subprocess.run(
        [
            ffmpeg_bin, "-y", "-i", src_path,
            "-af", "dynaudnorm",
            "-f", "segment",
            "-segment_time", str(segment_sec),
            "-ar", "16000", "-ac", "1", "-c:a", "pcm_s16le",
            pattern,
        ],
        capture_output=True,
        text=True,
    )
    if proc.returncode != 0:
        shutil.rmtree(chunk_dir, ignore_errors=True)
        raise HTTPException(
            status_code=400,
            detail=f"ffmpeg split failed: {proc.stderr.strip()[-300:]}"
        )
    chunks = sorted(
        os.path.join(chunk_dir, f) for f in os.listdir(chunk_dir)
        if f.startswith("chunk_") and f.endswith(".wav")
    )
    if not chunks:
        shutil.rmtree(chunk_dir, ignore_errors=True)
        return [src_path], None
    return chunks, chunk_dir


NOISE_TOKENS = {"[blank_audio]", "[silence]", "[music]", "(music)", "(silence)"}


@app.post("/transcribe")
async def transcribe_audio(
    file: UploadFile = File(...),
    language: str = Form("mixed"),
    model: str = Form(""),
    segment_sec: int = Form(120)
):
    lang_param = None if language == "mixed" or language not in SUPPORTED_LANGUAGES else language
    ext = os.path.splitext(file.filename or "")[1].lower()
    if ext not in {".webm", ".mp4", ".m4a", ".ogg", ".mp3", ".wav", ".flac", ".aac"}:
        ext = ".webm"

    # Stream upload to disk in 8MB chunks so even 1GB+ / 5-hour files never blow up RAM
    total_bytes = 0
    with tempfile.NamedTemporaryFile(delete=False, suffix=ext) as tmp:
        while True:
            buf = await file.read(8 * 1024 * 1024)
            if not buf:
                break
            tmp.write(buf)
            total_bytes += len(buf)
        tmp_path = tmp.name

    if total_bytes == 0:
        os.remove(tmp_path)
        raise HTTPException(status_code=400, detail="Uploaded audio file is empty.")

    chunk_dir = None
    converted = False
    decode_path = tmp_path
    try:
        whisper_model, used_model = get_model(model.strip() or None)
        if total_bytes > 25 * 1024 * 1024 and shutil.which("ffmpeg"):
            chunk_paths, chunk_dir = _split_audio_with_ffmpeg(tmp_path, max(30, min(600, segment_sec)))
        else:
            decode_path, converted = _convert_to_wav_if_needed(tmp_path)
            chunk_paths = [decode_path]

        results = []
        timeline = []
        offset_sec = 0.0
        detected_lang = language

        for cpath in chunk_paths:
            if cpath.lower().endswith(".wav"):
                audio_input, chunk_dur = _load_wav_as_float32(cpath)
            else:
                audio_input, chunk_dur = cpath, 0.0
            segments, info = whisper_model.transcribe(
                audio_input,
                language=lang_param,
                vad_filter=True,
                vad_parameters=dict(min_silence_duration_ms=1000)
            )
            if info.language:
                detected_lang = info.language
            for idx, seg in enumerate(segments):
                text = seg.text.strip()
                if not text or text.lower() in NOISE_TOKENS:
                    continue
                start_s = round(offset_sec + seg.start)
                end_s = max(start_s + 1, round(offset_sec + seg.end))
                speaker_id = f"SPEAKER_{(idx % 2) + 1}"
                results.append({
                    "start_offset_sec": start_s,
                    "end_offset_sec": end_s,
                    "speaker_id": speaker_id,
                    "language": detected_lang,
                    "text": text
                })
                timeline.append({
                    "type": "SPEECH",
                    "startSec": start_s,
                    "endSec": end_s,
                    "speakerId": speaker_id,
                    "language": detected_lang,
                    "text": text
                })
            offset_sec += chunk_dur or float(getattr(info, "duration", 0.0) or 0.0)

        return {
            "language": detected_lang,
            "model": used_model,
            "chunks_processed": len(chunk_paths),
            "size_mb": round(total_bytes / (1024 * 1024), 2),
            "segments": results,
            "timeline": timeline
        }
    except HTTPException:
        raise
    except Exception as exc:
        raise HTTPException(status_code=500, detail=f"Transcription failed: {exc}")
    finally:
        if chunk_dir and os.path.isdir(chunk_dir):
            shutil.rmtree(chunk_dir, ignore_errors=True)
        if converted and os.path.exists(decode_path):
            os.remove(decode_path)
        if os.path.exists(tmp_path):
            os.remove(tmp_path)


class TelegramPayload(BaseModel):
    bot_token: str
    chat_id: str
    thread_id: int | None = None
    text: str


@app.post("/send-telegram")
def send_telegram(payload: TelegramPayload):
    url = f"https://api.telegram.org/bot{payload.bot_token}/sendMessage"
    body = {"chat_id": payload.chat_id, "text": payload.text, "parse_mode": "Markdown"}
    if payload.thread_id:
        body["message_thread_id"] = payload.thread_id
    r = requests.post(url, json=body, timeout=15)
    return {"ok": r.ok, "status": r.status_code, "response": r.json()}


if __name__ == "__main__":
    import uvicorn
    # Host 0.0.0.0 allows mobile phones on the same Wi-Fi/LAN to connect
    uvicorn.run(app, host="0.0.0.0", port=8000)

