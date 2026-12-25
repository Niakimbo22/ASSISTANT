package com.google.android.keep;

import java.util.ArrayList;
import java.util.List;

/** 40 notes : courtes, très longues, listes, et une sans texte. `essai/keep.py` refait les mêmes pour comparer. */
class Notes {
    static final int COMBIEN = 40;
    final String titre, texte;
    final List<String> cases = new ArrayList<>();
    final List<Boolean> coches = new ArrayList<>();

    private Notes(String titre, String texte) { this.titre = titre; this.texte = texte; }

    static Notes numero(int n) {
        if (n % 10 == 7) {
            Notes l = new Notes("Liste " + n, null);
            for (int i = 1; i <= 60; i++) { l.cases.add("Article " + n + "." + i); l.coches.add(i % 4 == 0); }
            return l;
        }
        StringBuilder t = new StringBuilder("Début de la note " + n + ".");
        int phrases = n % 5 == 0 ? 400 : 2;
        for (int i = 1; i <= phrases; i++) t.append(i % 7 == 0 ? "\n" : " ").append("Phrase ").append(i).append(" de la note ").append(n).append(".");
        return new Notes(n % 6 == 0 ? "" : "Note " + n, t.toString());
    }
}
