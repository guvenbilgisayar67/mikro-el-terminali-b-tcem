package com.butcem.terminal;

import android.app.Activity;
import android.app.Dialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Siparişte okutulan ürünün tam ekranı. Bilgiler renkli kutularda, karışmasın diye her biri kendi renginde:
 * depo stokları (mavi), öneri (yeşil), son giriş (mor), son çıkış ve son girişten beri çıkan (turuncu), son iade (kırmızı).
 * Miktar en altta girilir. MiktarPenceresi gibi: açıkken yeni barkod okutulursa yazılı miktarla eklenir; miktar alanına
 * 8 haneden uzun sayı yazılırsa (klavye modunda okuyucu) barkod sayılır.
 */
final class SiparisUrunEkrani {
    static final int MAVI = Color.rgb(26, 86, 219), MAVI_ZEMIN = Color.rgb(232, 240, 254);
    static final int YESIL = Color.rgb(30, 142, 62), YESIL_ZEMIN = Color.rgb(230, 244, 234);
    static final int MOR = Color.rgb(124, 58, 237), MOR_ZEMIN = Color.rgb(243, 232, 255);
    static final int TURUNCU = Color.rgb(232, 113, 10), TURUNCU_ZEMIN = Color.rgb(255, 244, 229), TURUNCU_KOYU = Color.rgb(146, 64, 14);
    static final int KIRMIZI = Color.rgb(200, 30, 30), KIRMIZI_ZEMIN = Color.rgb(253, 232, 232);
    static final int KOYU = Color.rgb(31, 41, 51);

    private static Dialog acik;
    private static Runnable acikOnay;

    private SiparisUrunEkrani() { }

    /** Açık ekran varsa yazılı miktarla onaylar (yeni okutma geldiğinde). */
    static void acikIseOnayla() {
        if (acik != null && acik.isShowing() && acikOnay != null) {
            Runnable r = acikOnay;
            acikOnay = null;
            r.run();
            acik.dismiss();
        }
        acik = null;
    }

    /**
     * @param o merkezden gelen ürün bilgisi (/api/siparis-talep/urun); bağlantı yoksa null, o zaman yalnız miktar sorulur.
     */
    static void goster(final Activity a, String ad, String kod, String birim, double listede, final JSONObject o, final MiktarPenceresi.Sonuc s) {
        double oneri = o == null ? 0 : o.optDouble("miktar", 0);
        StringBuilder alt = new StringBuilder();
        if (o != null && o.optString("barkod").length() > 0 && !o.optString("barkod").equals(kod)) alt.append(o.optString("barkod")).append(" · ");
        alt.append(kod).append(" · ").append(birim);
        if (o != null && o.optString("kaynakAd").trim().length() > 0) alt.append(" · ").append(o.optString("kaynakAd").trim());
        final String b = birim;
        ac(a, "Sipariş · ürün", ad, alt.toString(), birim, listede, "Sipariş miktarı", listede == 0 && oneri > 0 ? oneri : 1, o == null ? null : new Doldur() {
            @Override public void doldur(LinearLayout icerik) {
                depoKutusu(a, icerik, o, b);
                oneriKutusu(a, icerik, o, b);
                girisCikis(a, icerik, o, b);
                iadeKutusu(a, icerik, o, b);
            }
        }, null, s);
    }

    interface Doldur { void doldur(LinearLayout icerik); }

    /** Miktar yazıldıkça çağrılır (toplam = listede + yazılan); true dönerse miktar uyarılı sayılır, Ekle'ye iki kez basılır. */
    interface Denetle { boolean degisti(double toplam); }

    /** Ortak tam ekran: üst çubuk, ürün başlığı, renkli kutular (doldur), altta miktar. doldur null ise bağlantı yok uyarısı. */
    static void ac(final Activity a, String ustBaslik, String ad, String altBilgi, String birim, final double listede, String miktarEtiketi,
                   double varsayilan, Doldur doldur, final Denetle denetle, final MiktarPenceresi.Sonuc s) {
        acikIseOnayla();
        MiktarPenceresi.acikIseOnayla();
        final Dialog d = new Dialog(a, android.R.style.Theme_Holo_Light_NoActionBar);

        LinearLayout kok = Ui.dikey(a);
        kok.setBackgroundColor(Color.rgb(244, 246, 248));

        TextView ust = Ui.yazi(a, "←  " + ustBaslik, 18, true);
        ust.setTextColor(Color.WHITE);
        ust.setBackgroundColor(Ui.VURGU);
        int up = Ui.dp(a, 14);
        ust.setPadding(up, up, up, up);
        kok.addView(ust, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout icerik = Ui.dikey(a);
        int p = Ui.dp(a, 12);
        icerik.setPadding(p, p, p, p);

        // Ürün başlığı
        LinearLayout baslik = Ui.dikey(a);
        baslik.setBackground(Ui.kart(a));
        baslik.setPadding(p, p, p, p);
        TextView adY = Ui.yazi(a, ad, 19, true);
        adY.setTextColor(KOYU);
        baslik.addView(adY);
        TextView altY = Ui.yazi(a, altBilgi, 13, false);
        altY.setTextColor(Ui.SOLUK);
        baslik.addView(altY);
        icerik.addView(baslik);

        if (doldur == null) {
            TextView y = Ui.yazi(a, "Merkeze bağlı değil: stok ve hareket bilgisi gösterilemiyor. Miktarı girip ekleyebilirsiniz.", 14, false);
            y.setTextColor(Ui.HATA);
            icerik.addView(y, Ui.genis(a, 10));
        } else {
            doldur.doldur(icerik);
        }

        ScrollView sv = new ScrollView(a);
        sv.addView(icerik);
        kok.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // Alt: miktar
        LinearLayout altPanel = Ui.dikey(a);
        altPanel.setBackgroundColor(Color.WHITE);
        altPanel.setPadding(p, p, p, p);
        TextView mBaslik = Ui.yazi(a, miktarEtiketi + " (listede " + Ui.miktar(listede) + " " + birim + ")", 13, false);
        mBaslik.setTextColor(Ui.SOLUK);
        altPanel.addView(mBaslik);
        LinearLayout satir = Ui.yatay(a);
        satir.setGravity(Gravity.CENTER_VERTICAL);
        final EditText e = new EditText(a);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setImeOptions(EditorInfo.IME_ACTION_DONE);
        e.setTextSize(28);
        e.setTypeface(Typeface.DEFAULT_BOLD);
        e.setText(Ui.miktar(varsayilan).replace(".", ""));
        e.selectAll();
        satir.addView(e, Ui.agirlik(a, 1, 0));
        TextView birimY = Ui.yazi(a, birim, 16, false);
        birimY.setTextColor(Ui.SOLUK);
        satir.addView(birimY, Ui.agirlik(a, 0, 6));
        Button ekle = Ui.dugme(a, "Ekle", true);
        satir.addView(ekle, Ui.agirlik(a, 0, 10));
        altPanel.addView(satir, Ui.genis(a, 4));
        final TextView uyari = Ui.yazi(a, "", 13, true);
        uyari.setTextColor(Ui.HATA);
        uyari.setVisibility(View.GONE);
        altPanel.addView(uyari, Ui.genis(a, 4));
        Button vazgec = Ui.dugme(a, "Vazgeç", false);
        altPanel.addView(vazgec, Ui.genis(a, 8));
        kok.addView(altPanel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final boolean[] bitti = { false };
        final Runnable onay = new Runnable() {
            @Override public void run() {
                if (bitti[0]) return;
                bitti[0] = true;
                String t = e.getText().toString().trim();
                if (t.length() >= 8 && t.matches("\\d+")) { s.ekle(1); s.barkod(t); return; }
                try {
                    double m = t.length() == 0 ? 1 : Double.parseDouble(t.replace(",", "."));
                    if (m <= 0 || m > 999999) throw new NumberFormatException();
                    s.ekle(m);
                } catch (NumberFormatException ex) {
                    Toast.makeText(a, "Geçersiz miktar, 1 eklendi. Satıra dokunarak düzeltebilirsiniz.", Toast.LENGTH_LONG).show();
                    s.ekle(1);
                }
            }
        };
        final Runnable iptal = new Runnable() {
            @Override public void run() { if (!bitti[0]) { bitti[0] = true; s.vazgec(); } }
        };
        // Denetim: yazılan miktar uyarılıysa (ör. stoktan fazla sevk) Ekle'ye ilk basışta uyarılır, ikinci basışta eklenir.
        final boolean[] uyarildi = { false };
        final Runnable denetim = new Runnable() {
            @Override public void run() {
                uyarildi[0] = false;
                if (denetle == null) return;
                double m;
                try { m = Double.parseDouble(e.getText().toString().trim().replace(",", ".")); } catch (NumberFormatException ex) { m = 0; }
                denetle.degisti(listede + m);
            }
        };
        e.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int x, int y, int z) { }
            @Override public void onTextChanged(CharSequence c, int x, int y, int z) { }
            @Override public void afterTextChanged(android.text.Editable ed) { uyari.setVisibility(View.GONE); denetim.run(); }
        });
        denetim.run();
        ekle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (denetle != null && !uyarildi[0]) {
                    double m;
                    try { m = Double.parseDouble(e.getText().toString().trim().replace(",", ".")); } catch (NumberFormatException ex) { m = 0; }
                    if (denetle.degisti(listede + m)) {
                        uyarildi[0] = true;
                        uyari.setText("Stoktan fazla! Yine de eklemek için Ekle'ye tekrar basın.");
                        uyari.setVisibility(View.VISIBLE);
                        return;
                    }
                }
                onay.run(); kapat(d);
            }
        });
        vazgec.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { iptal.run(); kapat(d); }
        });
        ust.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { iptal.run(); kapat(d); }
        });
        d.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override public void onCancel(DialogInterface x) { iptal.run(); if (acik == d) acik = null; }
        });
        e.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int id, KeyEvent k) {
                boolean enter = k != null && k.getKeyCode() == KeyEvent.KEYCODE_ENTER;
                if (id == EditorInfo.IME_ACTION_DONE || enter) {
                    if (k == null || k.getAction() == KeyEvent.ACTION_DOWN) { onay.run(); kapat(d); }
                    return true;
                }
                return false;
            }
        });

        d.setContentView(kok);
        if (d.getWindow() != null) {
            d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        acik = d;
        acikOnay = onay;
        d.show();
        e.requestFocus();
    }

    private static void kapat(Dialog d) {
        if (acik == d) { acik = null; acikOnay = null; }
        d.dismiss();
    }

    // --- Kutular ---

    /** Solunda renkli şerit olan açık renkli kutu; içine eklenecek dikey alanı döner. */
    static LinearLayout kutu(Activity a, LinearLayout ana, int renk, int zemin, String baslik, float agirlik, int solBosluk) {
        LinearLayout dis = Ui.yatay(a);
        GradientDrawable g = new GradientDrawable();
        g.setColor(zemin);
        g.setCornerRadius(Ui.dp(a, 10));
        dis.setBackground(g);
        View serit = new View(a);
        GradientDrawable sg = new GradientDrawable();
        sg.setColor(renk);
        sg.setCornerRadii(new float[]{Ui.dp(a, 10), Ui.dp(a, 10), 0, 0, 0, 0, Ui.dp(a, 10), Ui.dp(a, 10)});
        serit.setBackground(sg);
        dis.addView(serit, new LinearLayout.LayoutParams(Ui.dp(a, 5), ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout ic = Ui.dikey(a);
        int p = Ui.dp(a, 11);
        ic.setPadding(p, Ui.dp(a, 9), p, Ui.dp(a, 10));
        TextView b = Ui.yazi(a, baslik, 13, true);
        b.setTextColor(renk);
        ic.addView(b);
        dis.addView(ic, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (agirlik > 0) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, agirlik);
            lp.leftMargin = Ui.dp(a, solBosluk);
            ana.addView(dis, lp);
        } else {
            ana.addView(dis, Ui.genis(a, 10));
        }
        return ic;
    }

    static void satir(Activity a, LinearLayout ic, String sol, String sag, boolean kalin, int sagRenk, float boy) {
        LinearLayout s = Ui.yatay(a);
        TextView l = Ui.yazi(a, sol, boy, kalin);
        l.setTextColor(KOYU);
        s.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView r = Ui.yazi(a, sag, boy, true);
        r.setTextColor(sagRenk);
        r.setGravity(Gravity.END);
        s.addView(r);
        ic.addView(s, Ui.genis(a, 3));
    }

    static TextView not(Activity a, LinearLayout ic, String m, int renk) {
        TextView t = Ui.yazi(a, m, 13, false);
        t.setTextColor(renk);
        ic.addView(t, Ui.genis(a, 2));
        return t;
    }

    private static void depoKutusu(Activity a, LinearLayout ana, JSONObject o, String birim) {
        LinearLayout ic = kutu(a, ana, MAVI, MAVI_ZEMIN, "DEPO STOKLARI", 0, 0);
        JSONArray d = o.optJSONArray("depolar");
        if (d == null || d.length() == 0) {
            satir(a, ic, "Bu mağaza", Ui.miktar(o.optDouble("stok", 0)) + " " + birim, true, KOYU, 16);
            return;
        }
        for (int i = 0; i < d.length(); i++) {
            JSONObject x = d.optJSONObject(i);
            if (x == null) continue;
            boolean kendi = x.optBoolean("kendi"), merkez = x.optBoolean("merkez");
            double st = x.optDouble("stok", 0);
            String ad = x.optString("ad") + (kendi ? " (bu mağaza)" : merkez ? " (merkez depo)" : "");
            satir(a, ic, ad, Ui.miktar(st) + " " + birim, kendi, st < 0 ? Ui.HATA : KOYU, kendi ? 17 : 15);
        }
    }

    private static void oneriKutusu(Activity a, LinearLayout ana, JSONObject o, String birim) {
        LinearLayout ic = kutu(a, ana, YESIL, YESIL_ZEMIN, "ÖNERİ", 0, 0);
        satir(a, ic, "Önerilen sipariş", Ui.miktar(o.optDouble("miktar", 0)) + " " + birim, false, YESIL, 22);
        double satis = o.optDouble("satis", 0), gunluk = o.optDouble("gunluk", 0);
        long gun = gunluk > 0 ? Math.round(satis / gunluk) : 28;
        not(a, ic, "Son " + gun + " günde " + Ui.miktar(satis) + " " + birim + " satıldı · günlük " + Ui.miktar(gunluk)
                + " · açık sipariş " + Ui.miktar(o.optDouble("acik", 0)), Ui.SOLUK);
    }

    private static void girisCikis(Activity a, LinearLayout ana, JSONObject o, String birim) {
        LinearLayout ikili = Ui.yatay(a);
        ana.addView(ikili, Ui.genis(a, 10));

        LinearLayout g = kutu(a, ikili, MOR, MOR_ZEMIN, "SON GİRİŞ", 1, 0);
        String gt = tarih(o, "sonGiris");
        TextView gy = Ui.yazi(a, gt == null ? "yok" : gt, 18, true);
        gy.setTextColor(KOYU);
        g.addView(gy);
        if (gt != null) {
            StringBuilder b = new StringBuilder("depo".equals(o.optString("kaynakTur")) ? "Sevk" : "Alış");
            if (!o.isNull("sonGirisMiktar")) b.append(" · ").append(Ui.miktar(o.optDouble("sonGirisMiktar"))).append(" ").append(birim);
            if (o.optString("kaynakAd").trim().length() > 0) b.append(" · ").append(o.optString("kaynakAd").trim());
            not(a, g, b.toString(), Ui.SOLUK);
        } else {
            not(a, g, "son 1 yılda giriş yok", Ui.SOLUK);
        }

        LinearLayout c = kutu(a, ikili, TURUNCU, TURUNCU_ZEMIN, "SON ÇIKIŞ", 1, 8);
        String ct = tarih(o, "sonCikis");
        TextView cy = Ui.yazi(a, ct == null ? "yok" : ct, 18, true);
        cy.setTextColor(KOYU);
        c.addView(cy);
        if (ct != null) not(a, c, "sevk".equals(o.optString("sonCikisTur")) ? "Sevk (başka depoya)" : "Satış", Ui.SOLUK);
        if (!o.isNull("sonGiristenCikan")) {
            View cizgi = new View(a);
            cizgi.setBackgroundColor(TURUNCU);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 1));
            lp.topMargin = Ui.dp(a, 6);
            c.addView(cizgi, lp);
            not(a, c, "Son girişten beri", TURUNCU_KOYU);
            TextView n = Ui.yazi(a, Ui.miktar(o.optDouble("sonGiristenCikan", 0)) + " " + birim + " çıktı", 17, true);
            n.setTextColor(TURUNCU_KOYU);
            c.addView(n);
        }
    }

    private static void iadeKutusu(Activity a, LinearLayout ana, JSONObject o, String birim) {
        String it = tarih(o, "sonIade");
        LinearLayout ic = kutu(a, ana, KIRMIZI, KIRMIZI_ZEMIN, "SON İADE", 0, 0);
        if (it == null) { not(a, ic, "İade yok", Ui.SOLUK); return; }
        satir(a, ic, it, o.isNull("sonIadeMiktar") ? "" : Ui.miktar(o.optDouble("sonIadeMiktar")) + " " + birim, true, KOYU, 17);
        not(a, ic, ("alis_iade".equals(o.optString("sonIadeTur")) ? "Tedarikçiye" : "Müşteriden") + " · son giriş / çıkış tarihini etkilemez", Ui.SOLUK);
    }

    static String tarih(JSONObject o, String alan) {
        String t = o.isNull(alan) ? "" : o.optString(alan);
        return t.length() >= 10 ? t.substring(8, 10) + "." + t.substring(5, 7) + "." + t.substring(0, 4) : null;
    }
}
