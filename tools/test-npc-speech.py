"""Run with python tools/test-npc-speech.py after installing the speech extras."""
from pathlib import Path
import runpy
import time

speech = runpy.run_path(str(Path(__file__).with_name("npc-speech.py")))
import numpy as np
import parselmouth as pm


def measure(audio):
    sound = pm.Sound(audio, sampling_frequency=24000)
    pitch = sound.to_pitch().selected_array["frequency"]
    formants = sound.to_formant_burg(maximum_formant=4800)
    return np.array([np.median(pitch[pitch > 0])] + [
        np.nanmedian([formants.get_value_at_time(i, t) for t in np.arange(.2, .8, .01)])
        for i in (1, 2, 3)])


# A voiced vowel with stable, known resonances lets us separate F0 from the envelope.
t = np.arange(24000) / 24000
vowel = np.zeros_like(t)
for hz in range(130, 5000, 130):
    gain = sum(1 / (1 + ((hz - center) / 100) ** 2) for center in (720, 1440, 2700, 3600, 4500))
    vowel += gain * np.sin(2 * np.pi * hz * t)
vowel /= np.max(abs(vowel))
base = measure(vowel)
for pitch, formant in ((.72, 1), (1, .86), (.72, .86)):
    shifted = speech["masculine"](vowel, 24000, pitch, formant)
    ratio = measure(shifted) / base
    print("pitch, F1, F2, F3 ratios", ratio.round(3))
    assert len(shifted) == len(vowel)
    assert abs(ratio[0] - pitch) < .04
    assert np.all(abs(ratio[1:] - formant) < .12)
    assert abs(np.median(ratio[1:]) - formant) < .06

voice = speech["Synthesizer"]("amy-nano")
result = voice.synthesize("The airship is ready. Did you pack the spare sails?")
original = speech["pcm48"](result)
start = time.perf_counter()
for _ in range(10):
    lowered = speech["pcm48"](result, lower=True)
print("mean shift and conversion ms", (time.perf_counter() - start) * 100)
assert original == speech["pcm48"](result)
assert len(original) == len(lowered)
assert 0 < np.max(abs(np.frombuffer(lowered, "<i2").astype(float))) < 32767
