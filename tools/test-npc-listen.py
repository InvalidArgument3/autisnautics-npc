"""Run with python tools/test-npc-listen.py (no STT model download required)."""
import http.client
import io
import os
import runpy
import sys
import threading
import types
import unittest
from contextlib import redirect_stderr
from http.server import HTTPServer
from pathlib import Path
from unittest import mock

listen = runpy.run_path(str(Path(__file__).with_name("npc-listen.py")))


class ListenTest(unittest.TestCase):
    def test_clean_text(self):
        self.assertEqual("Ada, mine iron", listen["clean_text"]("  Ada,   mine\niron  "))
        self.assertEqual("", listen["clean_text"]("   "))
        self.assertEqual("", listen["clean_text"]("[BLANK_AUDIO]"))
        self.assertEqual("", listen["clean_text"]("(music)"))
        self.assertEqual(300, len(listen["clean_text"]("a" * 400)))

    def test_pcm_validation(self):
        with self.assertRaises(ValueError):
            listen["pcm16_to_float"](b"")
        with self.assertRaises(ValueError):
            listen["pcm16_to_float"](b"\x00\x01\x02")
        with self.assertRaises(ValueError):
            listen["pcm16_to_float"](b"\x00" * (listen["MAX_BYTES"] + 2))
        arr = listen["pcm16_to_float"](b"\x00\x80\xff\x7f")
        self.assertEqual(2, len(arr))
        self.assertAlmostEqual(-1.0, float(arr[0]), places=4)
        self.assertAlmostEqual(32767 / 32768.0, float(arr[1]), places=4)

    def test_http_endpoint(self):
        seen = []

        def fake_transcribe(audio):
            seen.append(len(audio))
            return "  Hey Ada, follow me  "

        server = HTTPServer(("127.0.0.1", 0), listen["make_handler"](fake_transcribe))
        port = server.server_address[1]
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            conn = http.client.HTTPConnection("127.0.0.1", port, timeout=3)
            conn.request("POST", "/transcribe", body=b"\x00\x00" * 160, headers={"Content-Type": "audio/x-pcm"})
            resp = conn.getresponse()
            body = resp.read()
            self.assertEqual(200, resp.status)
            self.assertTrue(resp.getheader("Content-Type", "").startswith("text/plain"))
            self.assertEqual(b"Hey Ada, follow me", body)
            self.assertEqual([160], seen)

            conn.request("POST", "/wrong", body=b"\x00\x00", headers={"Content-Type": "audio/x-pcm"})
            resp = conn.getresponse()
            resp.read()
            self.assertEqual(400, resp.status)

            conn.request("POST", "/transcribe", body=b"\x00\x00", headers={"Content-Type": "text/plain"})
            resp = conn.getresponse()
            resp.read()
            self.assertEqual(400, resp.status)

            conn.request("POST", "/transcribe", body=b"\x00\x01\x02", headers={"Content-Type": "audio/x-pcm"})
            resp = conn.getresponse()
            resp.read()
            self.assertEqual(400, resp.status)
            conn.close()
        finally:
            server.shutdown()
            server.server_close()

    def test_backend_auto_prefers_parakeet(self):
        calls = {}

        class FakeModel:
            def recognize(self, audio, sample_rate):
                calls["sample_rate"] = sample_rate
                calls["len"] = len(audio)
                return "Ada, mine iron."

        def fake_load_model(model_name, quantization=None, providers=None):
            calls["parakeet"] = (model_name, quantization, providers, os.environ.get("HF_HUB_OFFLINE"))
            return FakeModel()

        fake_onnx = types.SimpleNamespace(load_model=fake_load_model)
        with mock.patch.dict(sys.modules, {"onnx_asr": fake_onnx}):
            transcribe, backend, model = listen["load_transcriber"](None, "cpu", "int8", "en", True, backend="auto")
        self.assertEqual("parakeet", backend)
        self.assertEqual(listen["DEFAULT_PARAKEET_MODEL"], model)
        self.assertEqual(
            (listen["DEFAULT_PARAKEET_MODEL"], "int8", ["CPUExecutionProvider"], "1"),
            calls["parakeet"],
        )
        self.assertIsNone(os.environ.get("HF_HUB_OFFLINE"))
        audio = listen["pcm16_to_float"](b"\x00\x00" * 16)
        self.assertEqual("Ada, mine iron.", transcribe(audio))
        self.assertEqual(16000, calls["sample_rate"])
        self.assertEqual(16, calls["len"])

    def test_backend_auto_falls_back_to_whisper(self):
        calls = {}

        class FakeSegment:
            def __init__(self, text):
                self.text = text

        class FakeWhisperModel:
            def __init__(self, model_name, device, compute_type, local_files_only):
                calls["whisper"] = (model_name, device, compute_type, local_files_only)

            def transcribe(self, audio, **kwargs):
                return [FakeSegment("Follow me")], None

        def failing_load_model(*args, **kwargs):
            raise RuntimeError("missing cached files")

        fake_onnx = types.SimpleNamespace(load_model=failing_load_model)
        fake_whisper = types.SimpleNamespace(WhisperModel=FakeWhisperModel)
        stderr = io.StringIO()
        with mock.patch.dict(sys.modules, {"onnx_asr": fake_onnx, "faster_whisper": fake_whisper}):
            with redirect_stderr(stderr):
                transcribe, backend, model = listen["load_transcriber"](None, "cpu", "int8", "en", True, backend="auto")
        self.assertEqual("whisper", backend)
        self.assertEqual(listen["DEFAULT_WHISPER_MODEL"], model)
        self.assertEqual((listen["DEFAULT_WHISPER_MODEL"], "cpu", "int8", True), calls["whisper"])
        self.assertIn("falling back to faster-whisper", stderr.getvalue())
        self.assertEqual("Follow me", transcribe(listen["pcm16_to_float"](b"\x00\x00" * 16)))

    def test_backend_whisper_skips_parakeet(self):
        calls = {"parakeet_called": False}

        class FakeWhisperModel:
            def __init__(self, model_name, device, compute_type, local_files_only):
                calls["whisper"] = model_name

            def transcribe(self, audio, **kwargs):
                return [], None

        def should_not_call(*args, **kwargs):
            calls["parakeet_called"] = True
            raise AssertionError("parakeet should not be loaded when --backend whisper is set")

        fake_onnx = types.SimpleNamespace(load_model=should_not_call)
        fake_whisper = types.SimpleNamespace(WhisperModel=FakeWhisperModel)
        with mock.patch.dict(sys.modules, {"onnx_asr": fake_onnx, "faster_whisper": fake_whisper}):
            _, backend, model = listen["load_transcriber"]("small.en", "cpu", "int8", "en", False, backend="whisper")
        self.assertFalse(calls["parakeet_called"])
        self.assertEqual("whisper", backend)
        self.assertEqual("small.en", model)
        self.assertEqual("small.en", calls["whisper"])

    def test_backend_parakeet_requires_parakeet(self):
        with mock.patch.dict(sys.modules, {"onnx_asr": None}):
            with self.assertRaises(ModuleNotFoundError):
                listen["load_transcriber"](None, "cpu", "int8", "en", False, backend="parakeet")

    def test_onnx_option_mapping(self):
        self.assertEqual("int8", listen["_onnx_quantization"]("int8"))
        self.assertEqual("fp16", listen["_onnx_quantization"]("float16"))
        self.assertEqual("fp16", listen["_onnx_quantization"]("fp16"))
        self.assertIsNone(listen["_onnx_quantization"]("float32"))
        self.assertIsNone(listen["_onnx_quantization"]("fp32"))
        self.assertEqual(["CPUExecutionProvider"], listen["_onnx_providers"]("cpu"))
        self.assertEqual(["CUDAExecutionProvider", "CPUExecutionProvider"], listen["_onnx_providers"]("cuda"))


if __name__ == "__main__":
    unittest.main()
