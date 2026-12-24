"""Entraîne le classifieur « Talos » sur les fenêtres d'embeddings openWakeWord (16 × 96) et
l'exporte en ONNX (entrée [1, 16, 96], sortie [1, 1]).

Trois passes : à chaque fois, les faux réveils les plus forts trouvés dans des centaines d'heures
de son réel sont ajoutés, puis on réentraîne. Mesure finale : voir mesurer.py."""
import glob
import os
import sys

import numpy as np
import torch
import torch.nn as nn

torch.manual_seed(0)
torch.set_num_threads(2)
rng = np.random.default_rng(0)
ACAV = np.load("dl/acav.npy", mmap_mode="r")
# Gardées pour la mesure : jamais lues ici.
N_ACAV = len(ACAV) - 300_000


def fenetres(flux, pas=1):
    return np.lib.stride_tricks.sliding_window_view(flux, (16, 96))[::pas, 0]


class Classifieur(nn.Module):
    """Deux convolutions le long du temps (le mot peut être dit plus ou moins vite), puis une décision."""

    def __init__(self, c=64, h=96):
        super().__init__()
        self.norme = nn.LayerNorm(96)
        self.conv = nn.Sequential(
            nn.Conv1d(96, c, 3, padding=1), nn.ReLU(), nn.Dropout(0.15),
            nn.Conv1d(c, c, 3, padding=1), nn.ReLU(),
        )
        self.fin = nn.Sequential(nn.Flatten(), nn.Dropout(0.25), nn.Linear(c * 16, h), nn.LayerNorm(h), nn.ReLU(), nn.Linear(h, 1))

    def logit(self, x):
        return self.fin(self.conv(self.norme(x).transpose(1, 2)))

    def forward(self, x):
        return torch.sigmoid(self.logit(x))


def scores(model, x, bs=16384):
    model.eval()
    with torch.no_grad():
        return np.concatenate([model(torch.from_numpy(np.asarray(x[i:i + bs], np.float32))).squeeze(1).numpy() for i in range(0, len(x), bs)])


def entrainer(pos, sources, steps, lot=1024, depart=None):
    """[sources] : liste de (part du lot, fenêtres négatives)."""
    model = Classifieur()
    if depart is not None:
        model.load_state_dict(depart.state_dict())
    opt = torch.optim.AdamW(model.parameters(), lr=1e-3, weight_decay=1e-2)
    plan = torch.optim.lr_scheduler.OneCycleLR(opt, 2e-3, total_steps=steps, pct_start=0.15)
    perte = nn.BCEWithLogitsLoss(reduction="none")
    moyenne = {k: v.clone() for k, v in model.state_dict().items()}
    n_pos = lot // 4
    for step in range(steps):
        model.train()
        blocs = [pos[rng.integers(0, len(pos), n_pos)]]
        for part, x in sources:
            blocs.append(x[np.sort(rng.integers(0, len(x), int(part * (lot - n_pos))))])
        x = torch.from_numpy(np.concatenate([np.asarray(b, np.float32) for b in blocs]))
        y = torch.zeros(len(x))
        y[:n_pos] = 0.98
        x = x + 0.6 * torch.randn_like(x) * (torch.rand(len(x), 1, 1) < 0.4)
        # Un trou d'une trame ou deux : ne pas dépendre d'un seul instant du mot.
        trou = torch.rand(len(x), 16, 1) < 0.04
        x = x.masked_fill(trou, 0.0)
        z = model.logit(x).squeeze(1)
        p = torch.sigmoid(z.detach())
        # Poids croissant des négatifs, surtout ceux qui ressemblent encore au mot.
        w = torch.ones(len(x))
        w[n_pos:] = (1 + 5 * step / steps) * (0.3 + 3 * p[n_pos:])
        l = (perte(z, y) * w).mean()
        opt.zero_grad()
        l.backward()
        nn.utils.clip_grad_norm_(model.parameters(), 2.0)
        opt.step()
        plan.step()
        with torch.no_grad():
            for k, v in model.state_dict().items():
                moyenne[k].mul_(0.998).add_(v, alpha=0.002) if v.is_floating_point() else moyenne[k].copy_(v)
        if step % 2000 == 0:
            print("  étape", step, round(float(l), 4), flush=True)
    model.load_state_dict(moyenne)
    return model


def caler(model, de, vers):
    """Décale les scores : ce qui valait [de] vaut [vers]. Le réglage « confiance » de l'app garde
    ainsi le même sens d'un modèle à l'autre. Choisir [de] avec mesurer.py."""
    ecart = np.log(vers / (1 - vers)) - np.log(de / (1 - de))
    with torch.no_grad():
        model.fin[-1].bias += float(ecart)


def exporter(model, sortie):
    model.eval()
    torch.onnx.export(model, torch.zeros(1, 16, 96), sortie, input_names=["x"], output_names=["out"],
                      dynamic_axes={"x": {0: "n"}, "out": {0: "n"}}, opset_version=13, dynamo=False)
    print("exporté", sortie, flush=True)


def durs(model, blocs, seuil=0.1, maxi=60_000):
    """Les faux réveils du modèle dans du son réel."""
    trouves = []
    for x in blocs:
        s = scores(model, x)
        trouves.append(np.asarray(x[s > seuil], np.float16))
    trouves = np.concatenate(trouves)
    print("  faux réveils trouvés :", len(trouves), flush=True)
    return trouves[rng.permutation(len(trouves))[:maxi]]


if __name__ == "__main__":
    # Nombre d'étapes : 1.0 pour un entraînement soigné (~25 min sur 2 cœurs), 0.4 pour un essai.
    ampleur = float(sys.argv[2]) if len(sys.argv) > 2 else 1.0
    tout = lambda motif: np.concatenate([np.load(f) for f in sorted(glob.glob(f"data/{motif}*.npy"))])
    pos, proches = tout("X_pos_"), tout("X_neg_")
    # Sur le disque : 2 Go de moins en mémoire vive.
    if not os.path.exists("general.npy"):
        general = np.lib.format.open_memmap("general.npy", "w+", np.float16, (11_000 * 64, 16, 96))
        for i, b in enumerate(np.sort(rng.choice(N_ACAV // 64, 11_000, replace=False))):
            general[i * 64:(i + 1) * 64] = ACAV[b * 64:(b + 1) * 64]
        general.flush()
    general = np.load("general.npy", mmap_mode="r")
    francais = [np.load(f) for f in sorted(glob.glob("data/fr_*.npy")) if "test" not in f and "audio" not in f]
    anglais = np.load("dl/validation_set_features.npy", mmap_mode="r")
    anglais = np.asarray(anglais[: int(len(anglais) * 0.7)], np.float16)
    parole = np.concatenate([fenetres(f, 5) for f in francais + [anglais]])
    print("positifs", pos.shape, "proches", proches.shape, "général", general.shape, "parole", parole.shape, flush=True)

    if os.path.exists("talos_base.pt"):
        # Reprise après une interruption.
        model = Classifieur()
        model.load_state_dict(torch.load("talos_base.pt"))
    else:
        model = entrainer(pos, [(0.3, proches), (0.4, general), (0.3, parole)], int(8000 * ampleur))
        torch.save(model.state_dict(), "talos_base.pt")
    difficiles = np.zeros((0, 16, 96), np.float16)
    for passe in range(2):
        if not os.path.exists(f"durs_{passe}.npy"):
            flux = [ACAV[i:i + 100_000] for i in range(0, N_ACAV, 100_000)]
            np.save(f"durs_{passe}.npy", durs(model, flux + [fenetres(f, 2) for f in francais + [anglais]] + [proches]))
        difficiles = np.concatenate([difficiles, np.load(f"durs_{passe}.npy")])
        # Positifs que tout le monde rate : des clips mal prononcés, pas des « Talos ».
        s = scores(model, pos)
        garde = s > 0.02
        if os.path.exists(f"talos_{passe}.pt"):
            model.load_state_dict(torch.load(f"talos_{passe}.pt"))
            pos = pos[garde]
            continue
        print(f"passe {passe + 2} : {np.mean(~garde):.1%} de positifs écartés", flush=True)
        pos = pos[garde]
        model = entrainer(pos, [(0.2, proches), (0.25, general), (0.2, parole), (0.35, difficiles)], int(14000 * ampleur), depart=model)
        torch.save(model.state_dict(), f"talos_{passe}.pt")
    sortie = sys.argv[1] if len(sys.argv) > 1 else "talos.onnx"
    exporter(model, sortie)
