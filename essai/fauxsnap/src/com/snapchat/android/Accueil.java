package com.snapchat.android;

import android.app.Activity;
import android.os.*;
import android.text.*;
import android.util.Log;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.*;

/**
 * Les pièges du vrai (14.33) : la loupe n'a pas de nom, l'onglet ignore l'accessibilité et ne réagit
 * qu'au doigt, les résultats arrivent en retard et ne disent leur nom que dans leur description.
 * Toucher une ligne de la liste, écrire ou appeler fait planter : Talos n'a pas à le faire.
 */
public class Accueil extends Activity {
    static final String[] LISTE = {"Théo", "Le GIPN", "Maman", "Le foot"};
    static final String[] AMIS = {"Gaëlle", "Théo", "Le GIPN", "Le GIPN du lundi", "Maman", "Le foot"};
    private FrameLayout racine;
    private String page = "photo";
    private final Handler apres = new Handler(Looper.getMainLooper());

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        racine = new FrameLayout(this);
        racine.setFitsSystemWindows(true);
        setContentView(racine);
        apres.postDelayed(() -> montrer("photo"), 1500);
    }

    @Override public void onBackPressed() { if (page.equals("photo")) finish(); else montrer("chat"); }

    private <V extends View> V id(V v, String id) {
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View h, AccessibilityNodeInfo i) { super.onInitializeAccessibilityNodeInfo(h, i); i.setViewIdResourceName(id); }
        });
        return v;
    }
    private static void interdit(String quoi) { throw new IllegalStateException(quoi); }
    private TextView texte(String t) { TextView v = new TextView(this); v.setText(t); v.setTextSize(20); v.setPadding(40, 30, 40, 30); return v; }
    private void poser(View v, int l, int h, int g, int x, int y) { FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(l, h, g); p.leftMargin = x; p.topMargin = y; racine.addView(v, p); }

    private void montrer(String p) {
        page = p;
        Log.i("FAUXSNAP", "page " + p);
        racine.removeAllViews();
        boolean onglets = p.equals("photo") || p.equals("chat");
        if (onglets) {
            FrameLayout loupe = id(new FrameLayout(this), "com.snapchat.android:id/hova_header_search_icon");
            loupe.setBackgroundColor(0xFFCCCCCC);
            loupe.setOnClickListener(v -> montrer("recherche"));
            poser(loupe, 100, 100, Gravity.TOP, 140, 20);
            FrameLayout chat = id(new FrameLayout(this), "com.snapchat.android:id/ngs_chat_icon_container");
            chat.setBackgroundColor(0xFF66AAFF);
            chat.setOnTouchListener((v, e) -> { if (e.getAction() == MotionEvent.ACTION_UP) montrer("chat"); return true; });
            poser(chat, 200, 140, Gravity.BOTTOM, 220, 0);
        }
        if (p.equals("photo")) { Button b = new Button(this); b.setContentDescription("Camera Capture"); b.setOnClickListener(v -> interdit("photo prise")); poser(b, 220, 220, Gravity.CENTER, 0, 0); }
        else if (p.equals("chat")) {
            TextView titre = texte("Chat"); titre.setOnClickListener(v -> {}); poser(titre, -2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0, 0);
            LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL);
            for (String n : LISTE) { TextView v = texte(n + "\nNouveau Snap"); v.setOnClickListener(x -> interdit("Snap ouvert")); l.addView(v); }
            poser(l, -1, -2, Gravity.TOP, 0, 200);
        } else if (p.equals("recherche")) {
            EditText champ = id(new EditText(this), "search-textfield");
            poser(champ, -1, 150, Gravity.TOP, 0, 0);
            LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL);
            poser(l, -1, -2, Gravity.TOP, 0, 200);
            champ.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                public void onTextChanged(CharSequence s, int a, int b, int c) {}
                public void afterTextChanged(Editable e) { String q = e.toString().toLowerCase(); apres.postDelayed(() -> resultats(l, q), 1200); }
            });
        } else if (!onglets) {
            poser(texte(p), -2, -2, Gravity.TOP, 200, 0);
            Button b = new Button(this); b.setContentDescription("Appel vocal"); b.setOnClickListener(v -> interdit("appel lancé")); poser(b, 120, 120, Gravity.TOP | Gravity.END, 0, 0);
            EditText e = id(new EditText(this), "com.snapchat.android:id/chat_input_text_field"); e.setHint("Envoyer un Chat");
            e.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int a, int c, int d) {}
                public void onTextChanged(CharSequence s, int a, int c, int d) {}
                public void afterTextChanged(Editable x) { interdit("message écrit"); }
            });
            poser(e, -1, 150, Gravity.BOTTOM, 0, 0);
        }
    }

    private void resultats(LinearLayout l, String q) {
        l.removeAllViews();
        if (q.isEmpty()) return;
        for (String n : AMIS) if (n.toLowerCase().contains(q)) {
            LinearLayout c = id(new LinearLayout(this), "friend-result-cell");
            c.setPadding(30, 30, 30, 30); c.setOnClickListener(v -> montrer(n));
            TextView t = id(texte(""), "result-title"); t.setContentDescription(n); t.setMinWidth(500);
            c.addView(t); l.addView(c, new LinearLayout.LayoutParams(-1, -2));
        }
    }
}
