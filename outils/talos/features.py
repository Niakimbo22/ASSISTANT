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
    # Par lots : un flux d'une minute ferait sinon un tenseur énorme.
    nom = EMB.get_inputs()[0].name
    out = [EMB.run(None, {nom: wins[i:i + 64]})[0].reshape(-1, 96) for i in range(0, n, 64)]
    return np.concatenate(out)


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


class Ambiances:
    """Vrais bruits, musiques, pièces (ambiances.py), et vraie parole française pour les voix derrière."""

    def __init__(self, part, voix):
        z = np.load(f"data/ambiances_{part}.npz")
        self.bruits, self.musiques, self.salles = z["bruit"], z["musique"], z["salles"]
        self.voix = np.load(voix, mmap_mode="r")

    def extrait(self, banque, n, rng):
        x = banque[rng.integers(len(banque))].astype(np.float64)
        d = int(rng.integers(0, max(1, len(x) - n)))
        return np.resize(x[d:], n)

    def voix_derriere(self, n, rng):
        """La télé, ou plusieurs personnes qui parlent."""
        combien = int(rng.choice([1, 1, 2, 3]))
        x = [self.extrait(self.voix, n, rng) for _ in range(combien)]
        return sum(v / niveau(v) for v in x)

    def piece(self, a, rng):
        ir = self.salles[rng.integers(len(self.salles))].astype(np.float64)
        ir = ir[: int(np.nonzero(np.abs(ir) > 1e-4)[0][-1]) + 1]
        x = fftconvolve(a, ir)[: len(a) + 1600]
        return x[int(np.argmax(np.abs(ir))):]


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
    r = rng.random()
    if r < 0.35 and fonds is not None:
        a = fonds.piece(a, rng)
    elif r < 0.5:
        a = reverb(a, rng)
    if rng.random() < 0.3:
        lo, hi = rng.uniform(80, 400), rng.uniform(3000, 7500)
        sos = butter(4, [lo, hi], btype="band", fs=16000, output="sos")
        a = sosfilt(sos, a)
    return a


def niveau(x):
    return np.sqrt(np.mean(x.astype(np.float64) ** 2)) + 1e-9


def placer(clip, rng, fonds, fin=True, n=N_AUDIO, genre=None, ecart=None):
    """Pose [clip] dans un tampon de [n] échantillons, dans une ambiance vraisemblable : bruit,
    musique, vraie parole autour, ou presque silence. [fin] : le mot se termine à la fin du tampon.
    [genre] et [ecart] (en dB) imposent l'ambiance, pour mesurer."""
    buf = np.zeros(n)
    clip = clip[-(n - 4400):]
    end = n - int(rng.integers(0, 3600)) if fin else int(rng.integers(len(clip), n + 1))
    start = end - len(clip)
    buf[start:end] = clip
    fort = niveau(clip)
    genre = genre or rng.choice(["calme", "souffle", "bruit", "musique", "voix"], p=[0.15, 0.15, 0.25, 0.18, 0.27])
    if fonds is None and genre != "calme":
        genre = "souffle"
    if genre != "calme":
        f = (bruit(n, rng) if genre == "souffle" else fonds.voix_derriere(n, rng) if genre == "voix"
             else fonds.extrait(fonds.bruits if genre == "bruit" else fonds.musiques, n, rng))
        # Du bruit presque aussi fort que le mot, jusqu'à un fond à peine audible.
        buf += f / niveau(f) * fort / 10 ** ((rng.uniform(1, 24) if ecart is None else ecart) / 20)
    if rng.random() < 0.35 and fonds is not None and end < n - 200:
        # « Talos mets… » : la suite s'enchaîne sans pause.
        f = fonds.extrait(fonds.voix, n - end, rng)
        buf[end:end + len(f)] += f / niveau(f) * fort * rng.uniform(0.5, 1.2)
    pic = np.max(np.abs(buf)) + 1e-9
    buf = buf / pic * 10 ** (rng.uniform(-32, -1) / 20) * 32767
    buf += rng.standard_normal(n) * rng.uniform(1, 25)
    return np.clip(buf, -32768, 32767).astype(np.int16)


def main(kind, src, n_var, seed, fonds, out):
    """pos : une fenêtre par variante, calée sur la fin du mot. neg : plusieurs fenêtres par clip."""
    rng = np.random.default_rng(seed)
    clips = np.load(src, allow_pickle=True)
    fonds = Ambiances("train", fonds)
    X = []
    for i, c in enumerate(clips):
        for _ in range(n_var):
            if kind == "pos":
                X.append(embeddings(placer(augmenter(c, rng, fonds), rng, fonds))[-16:])
                continue
            n = max(N_AUDIO, len(c) + 12000)
            e = embeddings(placer(augmenter(c, rng, fonds), rng, fonds, fin=False, n=n))
            depart = np.arange(len(e) - 15)
            for d in rng.permutation(depart)[:5]:
                X.append(e[d:d + 16])
        if i % 1000 == 0:
            print(kind, i, "/", len(clips), flush=True)
    if kind == "neg":
        # Bruit seul et silence.
        for _ in range(6000):
            g = rng.integers(4)
            b = bruit(N_AUDIO, rng) if g == 0 else fonds.extrait([fonds.bruits, fonds.musiques, fonds.voix][g - 1], N_AUDIO, rng)
            buf = (b / niveau(b) * 10 ** rng.uniform(0.7, 3.7)).clip(-32768, 32767).astype(np.int16)
            X.append(embeddings(buf)[-16:])
    np.save(out, np.array(X, dtype=np.float16))
    print("fini", kind, len(X))


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4]), sys.argv[5], sys.argv[6])
