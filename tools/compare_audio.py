"""Explicit opt-in provider benchmark for consented 16 kHz mono PCM WAV files.

Example: python tools/compare_audio.py --send manifest.json
Manifest is a JSON list of {"file":"sample.wav","expected":"Hi.","facts":["Hi"]}.
Uses ELEVENLABS_API_KEY and GROQ_API_KEY. No audio, keys or returned text are logged.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import secrets
import time
import urllib.request
import wave

from evaluate import PROMPT, ask


def recognize(audio, remove_filler):
    boundary = secrets.token_hex(24)
    parts = []
    for key, value in {"model_id": "scribe_v3", "file_format": "pcm_s16le_16",
                       "no_verbatim": str(remove_filler).lower(), "tag_audio_events": "false"}.items():
        parts.append(f'--{boundary}\r\nContent-Disposition: form-data; name="{key}"\r\n\r\n{value}\r\n'.encode())
    parts += [f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="take.pcm"\r\n'
              'Content-Type: application/octet-stream\r\n\r\n'.encode(), audio, f'\r\n--{boundary}--\r\n'.encode()]
    request = urllib.request.Request("https://api.elevenlabs.io/v1/speech-to-text", b"".join(parts), {
        "Content-Type": f"multipart/form-data; boundary={boundary}", "xi-api-key": os.environ["ELEVENLABS_API_KEY"]})
    with urllib.request.urlopen(request, timeout=60) as response:
        return json.load(response)["text"]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path)
    parser.add_argument("--send", action="store_true", help="Send consented audio to ElevenLabs and transcripts to Groq. Charges may apply.")
    args = parser.parse_args()
    if not args.send or not all(os.environ.get(k) for k in ("ELEVENLABS_API_KEY", "GROQ_API_KEY")):
        parser.error("Provide both keys and --send to authorize live requests")
    print("prompt", hashlib.sha256(PROMPT.encode()).hexdigest()[:12])
    for index, case in enumerate(json.loads(args.manifest.read_text(encoding="utf-8"))):
        file = (args.manifest.parent / case["file"]).resolve()
        if not file.is_relative_to(args.manifest.parent.resolve()):
            parser.error("Audio must be inside the manifest folder")
        with wave.open(str(file)) as wav:
            if (wav.getframerate(), wav.getnchannels(), wav.getsampwidth()) != (16000, 1, 2) or not 1600 <= wav.getnframes() <= 9600000:
                parser.error("Expected 0.1–600 seconds of 16 kHz mono 16-bit audio")
            audio = wav.readframes(wav.getnframes())
        for clean in (True, False):
            start = time.monotonic()
            transcript = recognize(audio, clean)
            elapsed = time.monotonic() - start
            for model in (None, "openai/gpt-oss-120b", "openai/gpt-oss-20b"):
                result, _, extra = ask({"transcript": transcript}, model) if model else (transcript, {}, 0)
                missing = sum(fact not in result for fact in case.get("facts", []))
                print(index, clean, model or "ASR", "exact", result == case["expected"], "missing", missing, "ms", round(1000 * (elapsed + extra)))


if __name__ == "__main__":
    main()
