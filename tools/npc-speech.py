"""Loopback-only sanoTTS companion. See docs/npc-speech.md for optional dependencies."""
import os
from http.server import BaseHTTPRequestHandler, HTTPServer

os.environ["OPENBLAS_NUM_THREADS"] = "1"
import numpy as np
from sanotts import Synthesizer


def masculine(samples, rate, pitch=0.72, formant=0.86):
    """Praat PSOLA targets the original median F0 independently of vocal tract scaling."""
    try:
        import parselmouth as pm
    except ModuleNotFoundError:
        import warnings
        warnings.warn("Install praat-parselmouth==0.4.7 for the masculine preset. Using Amy.")
        return samples

    sound = pm.Sound(samples, sampling_frequency=rate)
    f0 = sound.to_pitch(pitch_floor=85, pitch_ceiling=420).selected_array["frequency"]
    voiced = f0[f0 > 0]
    if not voiced.size:
        return samples
    shifted = pm.praat.call(sound, "Change gender", 85, 420, formant,
                            float(np.median(voiced)) * pitch, 1.0, 1.0)
    audio = shifted.values[0]
    return np.pad(audio[:samples.size], (0, max(0, samples.size - audio.size)))


def pcm48(result, lower=False):
    samples = np.asarray(result.audio).reshape(-1)
    if not 0 < samples.size <= 15 * result.sample_rate:
        raise ValueError("invalid duration")
    if lower:
        samples = masculine(samples, result.sample_rate)
        samples = samples / max(1, np.max(np.abs(samples)) / 0.95)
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
            data = pcm48(voices[self.path].synthesize(text), self.path == "/amy-masculine")
        except Exception:
            return self.send_error(422)
        self.send_response(200)
        self.send_header("Content-Type", "audio/x-pcm")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


if __name__ == "__main__":
    voices = {"/" + name: Synthesizer(name) for name in ("amy-nano", "kristin-nano")}
    voices["/amy-masculine"] = voices["/amy-nano"]
    HTTPServer(("127.0.0.1", 31218), Speech).serve_forever()
