"""Run with python tools/test-npc-listen.py (no Whisper model download required)."""
import http.client
import runpy
import threading
import unittest
from http.server import HTTPServer
from pathlib import Path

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


if __name__ == "__main__":
    unittest.main()
