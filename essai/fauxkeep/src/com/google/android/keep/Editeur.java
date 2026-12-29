package com.google.android.keep;

import android.app.Activity;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;

/** Une note ouverte : un titre et un texte à modifier, ou une ligne par case et les cochées repliées. */
public class Editeur extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        Notes note = Notes.numero(getIntent().getIntExtra("n", 1));
        LinearLayout racine = new LinearLayout(this);
        racine.setOrientation(LinearLayout.VERTICAL); racine.setFitsSystemWindows(true);
        racine.addView(bouton("Revenir en haut de la page", v -> finish()));
        View corps = note.texte != null ? texte(note) : liste(note);
        racine.addView(corps, new LinearLayout.LayoutParams(-1, 0, 1));
        racine.addView(bouton("Supprimer", v -> { throw new IllegalStateException("une note a été supprimée"); }));
        setContentView(racine);
    }

    /** Keep a ses humeurs : une note d'où le retour ne marche pas, une d'où il ferme tout. Talos doit s'en remettre. */
    @Override public void onBackPressed() {
        int n = getIntent().getIntExtra("n", 1);
        if (n == 9) return;
        if (n == 4) finishAffinity(); else super.onBackPressed();
    }

    private Button bouton(String nom, View.OnClickListener l) { Button x = new Button(this); x.setText("·"); x.setContentDescription(nom); x.setOnClickListener(l); return x; }
    private EditText champ(String t, String indice) { EditText e = new EditText(this); e.setText(t); e.setHint(indice); return e; }

    private View texte(Notes n) {
        ScrollView s = new ScrollView(this);
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        c.addView(champ(n.titre, "Titre")); c.addView(champ(n.texte, "Note")); s.addView(c);
        return s;
    }

    private View liste(Notes n) {
        List<Integer> libres = new ArrayList<>(), faites = new ArrayList<>();
        for (int i = 0; i < n.cases.size(); i++) (n.coches.get(i) ? faites : libres).add(i);
        boolean[] deplie = {false};
        // La liste 17 ne défile qu'au doigt.
        boolean raide = n.titre.endsWith("17");
        ListView l = new ListView(this) {
            @Override public boolean performAccessibilityAction(int a, Bundle b) { return !(raide && a == android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) && super.performAccessibilityAction(a, b); }
        };
        l.setItemsCanFocus(true);
        l.setAdapter(new BaseAdapter() {
            public int getCount() { return 1 + libres.size() + 1 + (deplie[0] ? faites.size() : 0); }
            public Object getItem(int i) { return i; }
            public long getItemId(int i) { return i; }
            public View getView(int i, View v, ViewGroup p) {
                if (i == 0) return champ(n.titre, "Titre");
                if (i == 1 + libres.size()) { Button x = new Button(Editeur.this); x.setText(faites.size() + " éléments cochés"); x.setOnClickListener(q -> { deplie[0] = !deplie[0]; notifyDataSetChanged(); }); return x; }
                int k = i <= libres.size() ? libres.get(i - 1) : faites.get(i - 2 - libres.size());
                LinearLayout r = new LinearLayout(Editeur.this);
                CheckBox c = new CheckBox(Editeur.this); c.setChecked(n.coches.get(k));
                c.setOnCheckedChangeListener((q, o) -> { throw new IllegalStateException("une case a changé"); });
                r.addView(c); r.addView(champ(n.cases.get(k), "Élément de liste"), new LinearLayout.LayoutParams(0, -2, 1));
                return r;
            }
        });
        return l;
    }
}
