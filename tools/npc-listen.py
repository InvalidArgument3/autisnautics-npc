"""Loopback-only local STT companion using Parakeet ONNX (onnx-asr) or faster-whisper. See docs/npc-speech.md."""
import argparse
import os
import re
import sys
from http.server import BaseHTTPRequestHandler, HTTPServer

import numpy as np

SAMPLE_RATE = 16000
MAX_SECONDS = 10
MAX_BYTES = SAMPLE_RATE * 2 * MAX_SECONDS
DEFAULT_PARAKEET_MODEL = "nemo-parakeet-tdt-0.6b-v2"
DEFAULT_WHISPER_MODEL = "base.en"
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


def _onnx_quantization(compute_type):
    if compute_type in (None, "", "float32", "fp32"):
        return None
    if compute_type == "float16":
        return "fp16"
    return compute_type


def _onnx_providers(device):
    if device == "cuda":
        return ["CUDAExecutionProvider", "CPUExecutionProvider"]
    if device == "cpu":
        return ["CPUExecutionProvider"]
    return None


def load_parakeet(model_name, device, compute_type, offline):
    prev_env = os.environ.get("HF_HUB_OFFLINE")
    hf_constants = sys.modules.get("huggingface_hub.constants")
    prev_const = getattr(hf_constants, "HF_HUB_OFFLINE", None) if hf_constants is not None else None
    if offline:
        os.environ["HF_HUB_OFFLINE"] = "1"
        if hf_constants is not None:
            hf_constants.HF_HUB_OFFLINE = True
    try:
        import onnx_asr

        model = onnx_asr.load_model(
            model_name,
            quantization=_onnx_quantization(compute_type),
            providers=_onnx_providers(device),
        )
    finally:
        if offline:
            if prev_env is None:
                os.environ.pop("HF_HUB_OFFLINE", None)
            else:
                os.environ["HF_HUB_OFFLINE"] = prev_env
            if hf_constants is not None:
                hf_constants.HF_HUB_OFFLINE = prev_const

    def transcribe(audio):
        return model.recognize(audio, sample_rate=SAMPLE_RATE)

    return transcribe


def load_whisper(model_name, device, compute_type, language, offline):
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


def load_transcriber(model_name, device, compute_type, language, offline, backend="auto"):
    if backend not in ("auto", "parakeet", "whisper"):
        raise ValueError(f"unsupported backend: {backend}")

    if backend in ("auto", "parakeet"):
        parakeet_model = model_name or DEFAULT_PARAKEET_MODEL
        try:
            return load_parakeet(parakeet_model, device, compute_type, offline), "parakeet", parakeet_model
        except Exception as exc:
            if backend == "parakeet":
                raise
            print(
                f"Parakeet unavailable ({type(exc).__name__}: {exc}); falling back to faster-whisper.",
                file=sys.stderr,
            )

    whisper_model = model_name or DEFAULT_WHISPER_MODEL
    return load_whisper(whisper_model, device, compute_type, language, offline), "whisper", whisper_model


def main():
    parser = argparse.ArgumentParser(description="Local loopback STT service for autisnautics-npc.")
    parser.add_argument("--port", type=int, default=31219)
    parser.add_argument(
        "--backend",
        choices=("auto", "parakeet", "whisper"),
        default="auto",
        help="STT backend: auto tries Parakeet (onnx-asr) then falls back to faster-whisper.",
    )
    parser.add_argument(
        "--model",
        default=None,
        help=f"Model override (defaults: {DEFAULT_PARAKEET_MODEL} for parakeet, {DEFAULT_WHISPER_MODEL} for whisper).",
    )
    parser.add_argument("--device", default="cpu")
    parser.add_argument("--compute-type", default="int8")
    parser.add_argument("--language", default="en")
    parser.add_argument("--offline", action="store_true", help="Refuse model downloads; use local cache only.")
    args = parser.parse_args()

    transcribe, backend_used, model_used = load_transcriber(
        args.model,
        args.device,
        args.compute_type,
        args.language,
        args.offline,
        backend=args.backend,
    )
    server = HTTPServer(("127.0.0.1", args.port), make_handler(transcribe))
    print(f"NPC STT listening on http://127.0.0.1:{args.port}/transcribe (backend={backend_used}, model={model_used})")
    server.serve_forever()


if __name__ == "__main__":
    main()
