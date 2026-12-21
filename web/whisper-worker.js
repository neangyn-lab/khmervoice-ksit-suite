// Offline Whisper Web Worker for Mode C (On-Device Browser) file transcription
// Uses @huggingface/transformers (Xenova/whisper-tiny) with WASM fallback.
import { pipeline, env } from 'https://cdn.jsdelivr.net/npm/@huggingface/transformers@3.1.2';

env.allowLocalModels = false;
env.useBrowserCache = true;

let transcriber = null;
let loadedModel = null;

self.onmessage = async (event) => {
  const { id, type, audio, language, modelId } = event.data || {};
  try {
    if (type === 'transcribe') {
      const targetModel = modelId || 'Xenova/whisper-tiny';
      if (!transcriber || loadedModel !== targetModel) {
        self.postMessage({ id, type: 'status', message: `Loading ${targetModel}...` });
        transcriber = await pipeline('automatic-speech-recognition', targetModel, {
          device: 'wasm',
          progress_callback: (info) => {
            if (info && typeof info.progress === 'number') {
              self.postMessage({
                id,
                type: 'progress',
                file: info.file || '',
                progress: Math.round(info.progress)
              });
            }
          }
        });
        loadedModel = targetModel;
      }

      const lang = (!language || language === 'mixed') ? undefined : language;
      const result = await transcriber(audio, {
        language: lang,
        task: 'transcribe',
        chunk_length_s: 30,
        stride_length_s: 5,
        return_timestamps: true
      });

      const NOISE_TOKENS = new Set(['[blank_audio]', '[silence]', '[music]', '(music)', '(silence)']);
      const rawChunks = Array.isArray(result?.chunks) ? result.chunks : [];
      let segments = rawChunks
        .map((c, idx) => ({
          start_offset_sec: Math.round(c.timestamp?.[0] ?? idx * 5),
          end_offset_sec: Math.max(Math.round(c.timestamp?.[0] ?? idx * 5) + 1, Math.round(c.timestamp?.[1] ?? (c.timestamp?.[0] ?? idx * 5) + 4)),
          speaker_id: 'SPEAKER_1',
          language: language || 'mixed',
          text: (c.text || '').trim()
        }))
        .filter((s) => s.text.length > 0 && !NOISE_TOKENS.has(s.text.toLowerCase()));

      if (!segments.length && result?.text && result.text.trim() && !NOISE_TOKENS.has(result.text.trim().toLowerCase())) {
        segments = [{
          start_offset_sec: 0,
          end_offset_sec: 5,
          speaker_id: 'SPEAKER_1',
          language: language || 'mixed',
          text: result.text.trim()
        }];
      }

      self.postMessage({ id, type: 'done', segments });
    }
  } catch (err) {
    self.postMessage({ id, type: 'error', error: err?.message || String(err) });
  }
};

