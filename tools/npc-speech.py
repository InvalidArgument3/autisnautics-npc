"""Loopback-only sanoTTS companion. Install sanotts[piper]==0.7.1 separately."""
import os
from http.server import BaseHTTPRequestHandler, HTTPServer

os.environ["OPENBLAS_NUM_THREADS"] = "1"
import numpy as np
from sanotts import Synthesizer


def pcm48(result):
    samples = np.asarray(result.audio).reshape(-1)
    if not 0 < samples.size <= 15 * result.sample_rate:
        raise ValueError("invalid duration")
    times = np.arange(round(samples.size * 48000 / result.sample_rate)) * (result.sample_rate / 48000)
    audio = np.interp(times, np.arange(samples.size), samples)
    return (np.clip(audio, -1, 1) * 32767).astype("<i2").tobytes()


class Speech(BaseHTTPRequestHandler):
    timeout = 5

    def do_POST(self):
        try:
            size = int(self.headers.get("Content-Length", "0"))
            if self.path not in voices or not 0 < size <= 800:
                return self.send_error(400)
            text = self.rfile.read(size).decode()
            if not text.strip() or len(text) > 200:
                return self.send_error(400)
            data = pcm48(voices[self.path].synthesize(text))
        except Exception:
            return self.send_error(422)
        self.send_response(200)
        self.send_header("Content-Type", "audio/x-pcm")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


if __name__ == "__main__":
    voices = {"/" + name: Synthesizer(name) for name in ("amy-nano", "kristin-nano")}
    HTTPServer(("127.0.0.1", 31218), Speech).serve_forever()
