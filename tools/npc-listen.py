"""Loopback-only local STT companion using faster-whisper. See docs/npc-speech.md."""
import argparse
import re
from http.server import BaseHTTPRequestHandler, HTTPServer

import numpy as np

SAMPLE_RATE = 16000
MAX_SECONDS = 10
MAX_BYTES = SAMPLE_RATE * 2 * MAX_SECONDS
ARTIFACT_RE = re.compile(r"^[\[(][^\])]+[\])]$")
SPACE_RE = re.compile(r"\s+")


def clean_text(raw):
    text = SPACE_RE.sub(" ", (raw or "").strip())
    if not text or ARTIFACT_RE.match(text):
        return ""
    return text[:300]


def pcm16_to_float(data):
    if not 0 < len(data) <= MAX_BYTES or len(data) % 2 != 0:
        raise ValueError("invalid pcm length")
    return np.frombuffer(data, dtype="<i2").astype(np.float32) / 32768.0


def make_handler(transcribe):
    class Listen(BaseHTTPRequestHandler):
        timeout = 5

        def log_message(self, fmt, *args):
            pass

        def do_POST(self):
            try:
                size = int(self.headers.get("Content-Length", "0"))
                ctype = (self.headers.get("Content-Type") or "").lower()
                if self.path != "/transcribe" or not ctype.startswith("audio/x-pcm"):
                    return self.send_error(400)
                if not 0 < size <= MAX_BYTES or size % 2 != 0:
                    return self.send_error(400)
                raw = self.rfile.read(size)
                if len(raw) != size:
                    return self.send_error(400)
                audio = pcm16_to_float(raw)
                text = clean_text(transcribe(audio)).encode("utf-8")
            except ValueError:
                return self.send_error(400)
            except Exception:
                return self.send_error(422)
            self.send_response(200)
            self.send_header("Content-Type", "text/plain; charset=utf-8")
            self.send_header("Content-Length", str(len(text)))
            self.end_headers()
            self.wfile.write(text)

    return Listen


def load_transcriber(model_name, device, compute_type, language, offline):
    from faster_whisper import WhisperModel

    model = WhisperModel(
        model_name,
        device=device,
        compute_type=compute_type,
        local_files_only=offline,
    )

    def transcribe(audio):
        segments, _ = model.transcribe(
            audio,
            language=language or None,
            beam_size=1,
            vad_filter=False,
            condition_on_previous_text=False,
        )
        return " ".join(seg.text for seg in segments)

    return transcribe


def main():
    parser = argparse.ArgumentParser(description="Local loopback STT service for autisnautics-npc.")
    parser.add_argument("--port", type=int, default=31219)
    parser.add_argument("--model", default="base.en")
    parser.add_argument("--device", default="cpu")
    parser.add_argument("--compute-type", default="int8")
    parser.add_argument("--language", default="en")
    parser.add_argument("--offline", action="store_true", help="Refuse model downloads; use local cache only.")
    args = parser.parse_args()

    transcribe = load_transcriber(args.model, args.device, args.compute_type, args.language, args.offline)
    server = HTTPServer(("127.0.0.1", args.port), make_handler(transcribe))
    print(f"NPC STT listening on http://127.0.0.1:{args.port}/transcribe (model={args.model})")
    server.serve_forever()


if __name__ == "__main__":
    main()
