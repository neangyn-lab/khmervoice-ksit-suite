"""Split any huge 1GB+ / 3-5+ hour audio file into small 10-minute chunks (16kHz mono MP3/WAV).

Usage:
    python split_audio.py "path/to/meeting_5h.m4a"
    python split_audio.py "path/to/meeting_5h.m4a" --minutes 5 --format wav
"""
import argparse
import os
import shutil
import subprocess
import sys


def main():
    parser = argparse.ArgumentParser(description="Split long audio files for KhmerVoice AI Suite")
    parser.add_argument("input_file", help="Path to large audio file (.m4a, .mp3, .wav, .ogg, .webm)")
    parser.add_argument("--minutes", type=int, default=10, help="Chunk length in minutes (default: 10)")
    parser.add_argument("--format", choices=["wav", "mp3"], default="wav", help="Output format (default: wav)")
    args = parser.parse_args()

    ffmpeg_bin = shutil.which("ffmpeg")
    if not ffmpeg_bin:
        print("ERROR: ffmpeg is not installed or not in PATH.")
        sys.exit(1)

    src = os.path.abspath(args.input_file)
    if not os.path.isfile(src):
        print(f"ERROR: File not found: {src}")
        sys.exit(1)

    base = os.path.splitext(os.path.basename(src))[0]
    out_dir = os.path.join(os.path.dirname(src), f"{base}_chunks")
    os.makedirs(out_dir, exist_ok=True)
    seg_sec = max(60, args.minutes * 60)

    out_pattern = os.path.join(out_dir, f"{base}_part_%03d.{args.format}")
    cmd = [ffmpeg_bin, "-y", "-i", src, "-f", "segment", "-segment_time", str(seg_sec), "-ar", "16000", "-ac", "1"]
    if args.format == "wav":
        cmd += ["-c:a", "pcm_s16le", out_pattern]
    else:
        cmd += ["-b:a", "48k", out_pattern]

    print(f"Splitting {src} into {args.minutes}-minute {args.format} chunks...")
    proc = subprocess.run(cmd)
    if proc.returncode != 0:
        print("ERROR: ffmpeg split failed.")
        sys.exit(proc.returncode)

    files = sorted(f for f in os.listdir(out_dir) if f.startswith(f"{base}_part_"))
    print(f"Done! Created {len(files)} chunks in:\n  {out_dir}")


if __name__ == "__main__":
    main()
