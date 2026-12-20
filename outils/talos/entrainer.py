"""Entraîne le petit classifieur openWakeWord « Talos » sur les fenêtres d'embeddings (16 × 96)
et l'exporte en ONNX (entrée [1, 16, 96], sortie [1, 1]).

Deux passes : entraînement, puis recherche des faux positifs les plus forts dans la parole
réelle (« hard negatives ») et réentraînement avec eux."""
import numpy as np
import torch
import torch.nn as nn

torch.manual_seed(0)
torch.set_num_threads(2)
rng = np.random.default_rng(0)

pos = np.load("data/X_pos.npy")
neg_tts = np.load("data/X_neg.npy")

with open("acav_part.npy", "rb") as f:
    f.read(8)
    hlen = int.from_bytes(f.read(2), "little")
n_acav = (4_000_000_000 - 10 - hlen) // (16 * 96 * 2)
acav = np.memmap("acav_part.npy", dtype=np.float16, mode="r", offset=10 + hlen, shape=(n_acav, 16, 96))

# Flux de validation (parole réelle continue) : 70 % pour l'entraînement, 30 % pour mesurer.
stream = np.load("validation_set_features.npy").astype(np.float32)
cut = int(len(stream) * 0.7)
val_train_windows = np.lib.stride_tricks.sliding_window_view(stream[:cut], (16, 96))[:, 0]
val_eval = stream[cut:]

idx = rng.permutation(len(pos))
n_test = len(pos) // 10
pos_test, pos_train = pos[idx[:n_test]], pos[idx[n_test:]]
idx = rng.permutation(len(neg_tts))
neg_test, neg_train = neg_tts[idx[: len(neg_tts) // 10]], neg_tts[idx[len(neg_tts) // 10:]]

sel = np.sort(rng.choice(n_acav, 250_000, replace=False))
acav_train = np.asarray(acav[sel], dtype=np.float32)
vt = np.ascontiguousarray(val_train_windows[::5], dtype=np.float32)
generic = np.concatenate([acav_train, vt])
print("positifs", pos_train.shape, "TTS", neg_train.shape, "génériques", generic.shape, flush=True)


class Classifieur(nn.Module):
    def __init__(self, h=192):
        super().__init__()
        self.net = nn.Sequential(
            nn.Flatten(),
            nn.Linear(16 * 96, h), nn.LayerNorm(h), nn.ReLU(), nn.Dropout(0.2),
            nn.Linear(h, h), nn.LayerNorm(h), nn.ReLU(),
            nn.Linear(h, 1), nn.Sigmoid(),
        )

    def forward(self, x):
        return self.net(x)


def scores(model, x, bs=8192):
    out = []
    model.eval()
    with torch.no_grad():
        for i in range(0, len(x), bs):
            out.append(model(torch.as_tensor(np.asarray(x[i:i + bs], dtype=np.float32))).squeeze(1).numpy())
    return np.concatenate(out)


def entrainer(hard, steps):
    model = Classifieur()
    opt = torch.optim.Adam(model.parameters(), lr=1e-3, weight_decay=1e-5)
    bce = nn.BCELoss(reduction="none")
    P = torch.tensor(pos_train)
    NT = torch.tensor(neg_train)
    G = torch.from_numpy(generic)
    H = torch.from_numpy(hard) if hard is not None and len(hard) else None
    B = 512
    for step in range(steps):
        model.train()
        parts = [P[torch.randint(len(P), (B // 4,))], NT[torch.randint(len(NT), (B // 4,))]]
        if H is not None:
            parts += [G[torch.randint(len(G), (B // 4,))], H[torch.randint(len(H), (B // 4,))]]
        else:
            parts += [G[torch.randint(len(G), (B // 2,))]]
        x = torch.cat(parts)
        n_pos = len(parts[0])
        y = torch.cat([torch.ones(n_pos), torch.zeros(len(x) - n_pos)])
        w_neg = 1.0 + 14.0 * step / steps
        w = torch.cat([torch.ones(n_pos), torch.full((len(x) - n_pos,), w_neg)])
        # Petit bruit sur les embeddings : robustesse.
        x = x + 0.5 * torch.randn_like(x) * (torch.rand(len(x), 1, 1) < 0.3)
        loss = (bce(model(x).squeeze(1), y) * w).mean()
        opt.zero_grad()
        loss.backward()
        opt.step()
        if step == int(steps * 0.7):
            for g in opt.param_groups:
                g["lr"] = 2e-4
        if step % 2000 == 0:
            print("  étape", step, "perte", round(float(loss), 4), flush=True)
    return model


def bilan(model, nom):
    windows = np.lib.stride_tricks.sliding_window_view(val_eval, (16, 96))[:, 0]
    s_val = scores(model, windows)
    heures = len(val_eval) * 0.08 / 3600
    s_pos = scores(model, pos_test)
    s_neg = scores(model, neg_test)
    print(f"== {nom} ({heures:.1f} h de parole réelle jamais vue)")
    for seuil in [0.3, 0.5, 0.7, 0.8, 0.9, 0.95]:
        hits = np.nonzero(s_val >= seuil)[0]
        fp, last = 0, -100
        for h in hits:
            if h - last > 25:
                fp += 1
            last = h
        print(f"seuil {seuil:.2f} : rappel {np.mean(s_pos >= seuil):.3f} | proches FP {np.mean(s_neg >= seuil):.3f} | FP/h {fp / heures:.2f}", flush=True)


m1 = entrainer(None, 10000)
bilan(m1, "passe 1")

# Recherche des faux positifs les plus forts dans tout l'extrait ACAV et la parole d'entraînement.
print("recherche des faux positifs…", flush=True)
cand = []
for i in range(0, n_acav, 50_000):
    block = np.asarray(acav[i:i + 50_000], dtype=np.float32)
    s = scores(m1, block)
    cand.append(block[s > 0.2])
s = scores(m1, val_train_windows)
cand.append(np.asarray(val_train_windows[s > 0.2], dtype=np.float32))
s = scores(m1, neg_train)
cand.append(neg_train[s > 0.2])
hard = np.concatenate(cand)
print("faux positifs retenus", hard.shape, flush=True)

m2 = entrainer(hard, 14000)
bilan(m2, "passe 2")
torch.save(m2.state_dict(), "talos.pt")
m2.eval()
torch.onnx.export(m2, torch.zeros(1, 16, 96), "talos.onnx", input_names=["x.1"], output_names=["out"],
                  opset_version=13, dynamo=False)
print("exporté")
