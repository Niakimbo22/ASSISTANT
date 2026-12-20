"""Augmente les clips et calcule les fenêtres d'embeddings openWakeWord (16 × 96)."""
import sys
import numpy as np
import onnxruntime as ort
from scipy.signal import fftconvolve, butter, sosfilt

so = ort.SessionOptions()
so.intra_op_num_threads = 1
MEL = ort.InferenceSession("models/melspectrogram.onnx", so, providers=["CPUExecutionProvider"])
EMB = ort.InferenceSession("models/embedding_model.onnx", so, providers=["CPUExecutionProvider"])
N_AUDIO = 36000  # 2,25 s : assez pour 16 embeddings


def embeddings(audio_int16):
    x = audio_int16.astype(np.float32)[None, :]
    mel = np.squeeze(MEL.run(None, {MEL.get_inputs()[0].name: x})[0]) / 10 + 2  # (T, 32)
    n = (mel.shape[0] - 76) // 8 + 1
    wins = np.stack([mel[i * 8: i * 8 + 76] for i in range(n)])[:, :, :, None].astype(np.float32)
    out = EMB.run(None, {EMB.get_inputs()[0].name: wins})[0]
    return out.reshape(n, 96)


def bruit(n, rng):
    kind = rng.integers(3)
    w = rng.standard_normal(n)
    if kind == 0:
        return w
    f = np.fft.rfft(w)
    freqs = np.arange(len(f)) + 1
    f = f / (np.sqrt(freqs) if kind == 1 else freqs)
    out = np.fft.irfft(f, n)
    return out / (np.std(out) + 1e-9)


def reverb(a, rng):
    sr = 16000
    rt60 = rng.uniform(0.15, 0.7)
    n = int(sr * rt60)
    t = np.arange(n) / sr
    ir = rng.standard_normal(n) * np.exp(-6.9 * t / rt60)
    ir[0] = 1.0
    wet = fftconvolve(a, ir)[: len(a)]
    wet = wet / (np.max(np.abs(wet)) + 1e-9) * np.max(np.abs(a))
    m = rng.uniform(0.2, 0.8)
    return (1 - m) * a + m * wet


def augmenter(a, rng, fonds):
    a = a.astype(np.float64)
    if rng.random() < 0.4:
        a = reverb(a, rng)
    if rng.random() < 0.3:
        lo, hi = rng.uniform(80, 400), rng.uniform(3000, 7500)
        sos = butter(4, [lo, hi], btype="band", fs=16000, output="sos")
        a = sosfilt(sos, a)
    return a


def placer(clip, rng, fonds, fin=True):
    """Pose [clip] dans un tampon de N_AUDIO échantillons, avec un fond sonore."""
    buf = np.zeros(N_AUDIO)
    clip = clip[-(N_AUDIO - 800):]
    if fin:
        end = N_AUDIO - int(rng.integers(0, 3200))
    else:
        end = int(rng.integers(len(clip), N_AUDIO + 1))
    start = max(0, end - len(clip))
    buf[start:end] = clip[len(clip) - (end - start):]
    peak = np.max(np.abs(buf)) + 1e-9
    level = 10 ** (rng.uniform(-22, -1) / 20) * 32767
    buf = buf / peak * level
    sig_rms = np.sqrt(np.mean(clip.astype(np.float64) ** 2)) / peak * level + 1e-9
    r = rng.random()
    if r < 0.6:
        snr = rng.uniform(3, 30)
        buf += bruit(N_AUDIO, rng) * sig_rms / 10 ** (snr / 20)
    elif r < 0.85 and fonds is not None:
        f = fonds[rng.integers(len(fonds))].astype(np.float64)
        f = np.resize(f, N_AUDIO)
        snr = rng.uniform(6, 20)
        frms = np.sqrt(np.mean(f ** 2)) + 1e-9
        buf += f / frms * sig_rms / 10 ** (snr / 20)
    else:
        buf += rng.standard_normal(N_AUDIO) * rng.uniform(1, 30)
    return np.clip(buf, -32768, 32767).astype(np.int16)


def main(kind, src, n_var, seed, out):
    rng = np.random.default_rng(seed)
    clips = np.load(src, allow_pickle=True)
    fonds = np.load("data/neg_fonds.npy", allow_pickle=True) if kind == "pos" else clips
    X = []
    for i, c in enumerate(clips):
        for _ in range(n_var):
            a = augmenter(c, rng, fonds)
            buf = placer(a, rng, fonds, fin=(kind == "pos" or rng.random() < 0.5))
            X.append(embeddings(buf)[-16:])
        if i % 500 == 0:
            print(kind, i, flush=True)
    if kind == "neg":
        # Fenêtres de bruit seul et de silence.
        for _ in range(3000):
            buf = (bruit(N_AUDIO, rng) * rng.uniform(5, 3000)).clip(-32768, 32767).astype(np.int16)
            X.append(embeddings(buf)[-16:])
    np.save(out, np.array(X, dtype=np.float32))
    print("fini", kind, len(X))


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4]), sys.argv[5])
