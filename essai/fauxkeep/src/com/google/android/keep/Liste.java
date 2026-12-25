package com.google.android.keep;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.*;
import android.widget.*;

/** La liste, en deux colonnes ; chaque carte ne montre que le début de sa note. */
public class Liste extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        FrameLayout racine = new FrameLayout(this);
        racine.setFitsSystemWindows(true);
        ListView liste = new ListView(this);
        liste.setDivider(null);
        TextView recherche = new TextView(this);
        recherche.setText("Rechercher dans vos notes"); recherche.setPadding(40, 40, 40, 40);
        recherche.setOnClickListener(v -> { throw new IllegalStateException("la recherche a été touchée"); });
        liste.addHeaderView(recherche);
        liste.setAdapter(new BaseAdapter() {
            public int getCount() { return Notes.COMBIEN / 2; }
            public Object getItem(int i) { return i; }
            public long getItemId(int i) { return i; }
            public View getView(int i, View v, ViewGroup p) {
                LinearLayout rang = new LinearLayout(Liste.this);
                rang.addView(carte(i * 2 + 1), new LinearLayout.LayoutParams(0, -2, 1));
                rang.addView(carte(i * 2 + 2), new LinearLayout.LayoutParams(0, -2, 1));
                return rang;
            }
        });
        racine.addView(liste);
        Button plus = new Button(this);
        plus.setText("+"); plus.setContentDescription("Nouvelle note");
        plus.setOnClickListener(v -> { throw new IllegalStateException("une note a été créée"); });
        racine.addView(plus, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));
        setContentView(racine);
    }

    private View carte(int n) {
        Notes note = Notes.numero(n);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL); c.setPadding(30, 30, 30, 30);
        if (!note.titre.isEmpty()) { TextView t = new TextView(this); t.setText(note.titre); t.setTextSize(18); c.addView(t); }
        String debut = note.texte != null ? note.texte : String.join("\n", note.cases.subList(0, 4));
        TextView t = new TextView(this);
        t.setText(debut.length() > 90 ? debut.substring(0, 90) : debut); t.setMaxLines(n % 3 == 0 ? 9 : 4); c.addView(t);
        c.setOnClickListener(v -> startActivity(new Intent(this, Editeur.class).putExtra("n", n)));
        return c;
    }
}
