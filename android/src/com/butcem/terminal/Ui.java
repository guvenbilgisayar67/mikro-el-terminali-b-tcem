package com.butcem.terminal;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/** Kod ile kurulan ekranlar için ortak görünüm parçaları. */
final class Ui {
    static final int VURGU = Color.rgb(31, 111, 80);
    static final int SOLUK = Color.rgb(95, 107, 122);
    static final int HATA = Color.rgb(180, 35, 24);

    private static final DecimalFormat PARA =
            new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(new Locale("tr", "TR")));
    private static final DecimalFormat MIKTAR =
            new DecimalFormat("#,##0.###", DecimalFormatSymbols.getInstance(new Locale("tr", "TR")));

    static String para(double d) { return PARA.format(d); }
    static String miktar(double d) { return MIKTAR.format(d); }

    static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    static LinearLayout dikey(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout yatay(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static TextView yazi(Context c, String s, float sp, boolean kalin) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(Color.rgb(27, 31, 36));
        if (kalin) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static Button dugme(Context c, String s, boolean birincil) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(c, 6));
        if (birincil) {
            g.setColor(VURGU);
            b.setTextColor(Color.WHITE);
        } else {
            g.setColor(Color.WHITE);
            g.setStroke(dp(c, 1), Color.rgb(200, 205, 212));
            b.setTextColor(VURGU);
        }
        b.setBackground(g);
        return b;
    }

    static LinearLayout.LayoutParams genis(Context c, int ustBosluk) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(c, ustBosluk);
        return p;
    }

    static LinearLayout.LayoutParams agirlik(Context c, float w, int solBosluk) {
        // Ağırlık 0: kendi genişliği (0 genişlik + 0 ağırlık görünmez olurdu).
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w == 0 ? LinearLayout.LayoutParams.WRAP_CONTENT : 0,
                LinearLayout.LayoutParams.WRAP_CONTENT, w);
        p.leftMargin = dp(c, solBosluk);
        return p;
    }

    /** Beyaz, ince çerçeveli kart zemini. */
    static GradientDrawable kart(Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.WHITE);
        g.setCornerRadius(dp(c, 14));
        g.setStroke(dp(c, 1), Color.rgb(221, 227, 234));
        return g;
    }

    /** Menü kutusu: üstte renkli simge, altta ad; sağ üstte isteğe bağlı sayı rozeti. */
    static LinearLayout karo(Context c, String simge, int renk, String ad, String rozet) {
        LinearLayout k = dikey(c);
        k.setGravity(Gravity.CENTER);
        k.setBackground(kart(c));
        int p = dp(c, 8);
        k.setPadding(p, p, p, p);
        k.setClickable(true);
        TextView s = yazi(c, simge, 24, false);
        s.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(renk);
        g.setCornerRadius(dp(c, 12));
        s.setBackground(g);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48));
        k.addView(s, sp);
        TextView t = yazi(c, ad, 14, true);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(c, 8);
        k.addView(t, tp);
        if (rozet != null && rozet.length() > 0) {
            TextView r = yazi(c, rozet, 12, true);
            r.setTextColor(Color.WHITE);
            GradientDrawable rg = new GradientDrawable();
            rg.setColor(HATA);
            rg.setCornerRadius(dp(c, 10));
            r.setBackground(rg);
            r.setPadding(dp(c, 7), 0, dp(c, 7), 0);
            k.addView(r, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        return k;
    }

    /**
     * Ana menü kutusu (büyük): renkli degrade zemin, solda üstte yarı saydam çerçeve içinde beyaz simge (vektör),
     * altta beyaz ad; sağ üstte isteğe bağlı kırmızı sayı rozeti.
     */
    static android.widget.FrameLayout buyukKaro(Context c, int simge, int renk1, int renk2, String ad, String rozet) {
        android.widget.FrameLayout f = new android.widget.FrameLayout(c);
        GradientDrawable z = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{renk1, renk2});
        z.setCornerRadius(dp(c, 16));
        f.setBackground(z);
        f.setElevation(dp(c, 3));
        f.setClickable(true);
        f.setForeground(c.getDrawable(android.R.drawable.list_selector_background));
        LinearLayout k = dikey(c);
        int p = dp(c, 12);
        k.setPadding(p, p, p, p);
        android.widget.ImageView iv = new android.widget.ImageView(c);
        iv.setImageResource(simge);
        int ip = dp(c, 9);
        iv.setPadding(ip, ip, ip, ip);
        GradientDrawable ig = new GradientDrawable();
        ig.setColor(Color.argb(51, 255, 255, 255));
        ig.setStroke(dp(c, 1), Color.argb(89, 255, 255, 255));
        ig.setCornerRadius(dp(c, 14));
        iv.setBackground(ig);
        k.addView(iv, new LinearLayout.LayoutParams(dp(c, 56), dp(c, 56)));
        android.view.View bosluk = new android.view.View(c);
        k.addView(bosluk, new LinearLayout.LayoutParams(1, 0, 1));
        TextView t = yazi(c, ad, 16, true);
        t.setTextColor(Color.WHITE);
        t.setMaxLines(2);
        k.addView(t);
        f.addView(k, new android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        if (rozet != null && rozet.length() > 0) {
            TextView r = yazi(c, rozet, 13, true);
            r.setTextColor(Color.WHITE);
            r.setGravity(Gravity.CENTER);
            GradientDrawable rg = new GradientDrawable();
            rg.setColor(Color.rgb(239, 68, 68));
            rg.setStroke(dp(c, 2), Color.WHITE);
            rg.setCornerRadius(dp(c, 12));
            r.setBackground(rg);
            r.setPadding(dp(c, 8), dp(c, 1), dp(c, 8), dp(c, 1));
            android.widget.FrameLayout.LayoutParams rp = new android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
            rp.setMargins(0, dp(c, 10), dp(c, 10), 0);
            f.addView(r, rp);
        }
        return f;
    }
}
