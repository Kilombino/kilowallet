#!/usr/bin/env python3
"""Synthesizes the payment sounds (res/raw/pay_sent.wav, pay_received.wav, pay_bridge.wav): bell-like tones with a
light shimmer, no samples from anywhere else. Deterministic: same files on every run."""
import numpy as np, wave, sys, os

SR = 44100

def bell(f, dur, amp=1.0, decay=4.0):
    t = np.arange(int(SR * dur)) / SR
    env = np.exp(-decay * t) * np.minimum(1, t / 0.004)
    # a bell: the fundamental plus a few inharmonic partials that die faster
    parts = [(1.0, 1.0, 1.0), (2.0, 0.45, 1.6), (2.76, 0.25, 2.2), (5.4, 0.12, 3.5), (8.93, 0.06, 5.0)]
    s = sum(a * np.sin(2 * np.pi * f * r * t) * np.exp(-decay * (k - 1) * t) for r, a, k in parts)
    return amp * env * s

def place(buf, sig, at):
    i = int(SR * at)
    end = min(len(buf), i + len(sig))
    buf[i:end] += sig[: end - i]

def sparkle(buf, start, length, n, seed, lo=2600, hi=5200, amp=0.10):
    rng = np.random.default_rng(seed)
    for _ in range(n):
        place(buf, bell(rng.uniform(lo, hi), 0.25, amp * rng.uniform(0.5, 1.0), decay=14), start + rng.uniform(0, length))

def whoosh(buf, start, dur, f0, f1, amp=0.18):
    t = np.arange(int(SR * dur)) / SR
    f = f0 * (f1 / f0) ** (t / dur)
    phase = 2 * np.pi * np.cumsum(f) / SR
    env = np.sin(np.pi * t / dur) ** 2
    place(buf, amp * env * np.sin(phase), start)

def finish(buf, path):
    buf = buf / max(1e-9, np.max(np.abs(buf))) * 0.6
    fade = int(SR * 0.08)
    buf[-fade:] *= np.linspace(1, 0, fade)
    with wave.open(path, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR)
        w.writeframes((buf * 32767).astype("<i2").tobytes())

out = sys.argv[1] if len(sys.argv) > 1 else "."
# Sent: a rising swish, then two bright bells (G6, D7) and a little sparkle.
b = np.zeros(int(SR * 1.3))
whoosh(b, 0.0, 0.32, 500, 2400)
place(b, bell(1567.98, 1.0, 0.9), 0.24)
place(b, bell(2349.32, 1.0, 0.8), 0.38)
sparkle(b, 0.30, 0.45, 9, seed=7)
finish(b, os.path.join(out, "pay_sent.wav"))
# Received: an upward arpeggio (C6 E6 G6 C7) with shimmer, like coins landing.
b = np.zeros(int(SR * 1.5))
for i, f in enumerate([1046.50, 1318.51, 1567.98, 2093.00]):
    place(b, bell(f, 1.1, 0.85), 0.09 * i)
sparkle(b, 0.20, 0.60, 12, seed=11)
finish(b, os.path.join(out, "pay_received.wav"))
# Bridge (1.8.13): a payment crossed to the other chain. A swish that rises all the way across,
# a bright fanfare arpeggio landing on the far side (C6 E6 G6 C7 E7) and a wide sparkle. ~1.9 s.
b = np.zeros(int(SR * 1.9))
whoosh(b, 0.0, 0.55, 300, 3200, amp=0.22)
for i, f in enumerate([1046.50, 1318.51, 1567.98, 2093.00, 2637.02]):
    place(b, bell(f, 1.2, 0.8 + 0.04 * i, decay=3.4), 0.36 + 0.085 * i)
place(b, bell(1046.50, 1.3, 0.5, decay=2.6), 0.78)
sparkle(b, 0.55, 0.9, 22, seed=23, amp=0.09)
finish(b, os.path.join(out, "pay_bridge.wav"))
