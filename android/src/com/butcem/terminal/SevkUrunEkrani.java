package com.butcem.terminal;

import android.app.Activity;
import android.graphics.Color;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Depolar arası sevkte okutulan ürünün tam ekranı (SiparisUrunEkrani'nın ortak iskeletiyle):
 * kendi stoğu (mor; yazılan miktara göre sevkten sonra kalan), gidecek deponun bu ürünü en son aldığı giriş
 * (turuncu; sevk ya da fatura, son giriş sevkse ayrıca son faturalı alış), depo stokları (mavi; gidecek depo vurgulu).
 * Kendi stoğundan fazla yazılırsa uyarır; Ekle'ye ikinci basışta yine de eklenir.
 */
final class SevkUrunEkrani {
    private static final int VURGU_ZEMIN = Color.rgb(255, 244, 229), VURGU_YAZI = Color.rgb(146, 64, 14), MOR_KOYU = Color.rgb(91, 33, 182);

    private SevkUrunEkrani() { }

    /**
     * @param o /api/sevk/urun?cikis=&giris= cevabı; bağlantı yoksa null.
     */
    static void goster(final Activity a, String ad, String kod, String birim, double listede, final JSONObject o,
                       final String cikisAdi, final int girisDepo, final String girisAdi, MiktarPenceresi.Sonuc s) {
        String alt = (o != null && o.optString("barkod").length() > 0 ? "Barkod " + o.optString("barkod") + "\n" : "")
                + "Stok kodu " + kod + " · birim " + birim;
        final String b = birim;
        final TextView[] kalan = new TextView[1];
        final double kendi = o == null ? Double.NaN : o.optDouble("kendiStok", 0);
        SiparisUrunEkrani.Doldur doldur = o == null ? null : new SiparisUrunEkrani.Doldur() {
            @Override public void doldur(LinearLayout icerik) {
                yon(a, icerik, cikisAdi, girisAdi);
                LinearLayout k = SiparisUrunEkrani.kutu(a, icerik, SiparisUrunEkrani.MOR, SiparisUrunEkrani.MOR_ZEMIN,
                        "KENDİ STOĞUM" + (cikisAdi.length() > 0 ? " (" + cikisAdi + ")" : ""), 0, 0);
                TextView m = Ui.yazi(a, Ui.miktar(kendi) + " " + b, 28, true);
                m.setTextColor(kendi < 0 ? Ui.HATA : MOR_KOYU);
                k.addView(m);
                kalan[0] = SiparisUrunEkrani.not(a, k, "", Ui.SOLUK);
                karsiGiris(a, icerik, o, girisAdi, b);
                depolar(a, icerik, o, girisDepo, b);
            }
        };
        SiparisUrunEkrani.Denetle denetle = o == null ? null : new SiparisUrunEkrani.Denetle() {
            @Override public boolean degisti(double toplam) {
                double kalir = kendi - toplam;
                if (kalan[0] != null) {
                    kalan[0].setText(kalir < 0 ? "Stoktan " + Ui.miktar(-kalir) + " " + b + " fazla sevk ediliyor!"
                            : "Sevkten sonra kalacak: " + Ui.miktar(kalir) + " " + b);
                    kalan[0].setTextColor(kalir < 0 ? Ui.HATA : Ui.SOLUK);
                }
                return kalir < 0;
            }
        };
        SiparisUrunEkrani.ac(a, "Depolar arası sevk", ad, alt, birim, listede, "Sevk miktarı", 1, doldur, denetle, s);
    }

    private static void yon(Activity a, LinearLayout icerik, String cikis, String giris) {
        TextView t = Ui.yazi(a, "Çıkış  " + cikis + "   ➜   Giriş  " + giris, 15, true);
        t.setTextColor(SiparisUrunEkrani.KOYU);
        t.setBackground(Ui.kart(a));
        int p = Ui.dp(a, 10);
        t.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = Ui.genis(a, 0);
        lp.bottomMargin = Ui.dp(a, 10);
        icerik.addView(t, 0, lp);
    }

    private static void karsiGiris(Activity a, LinearLayout icerik, JSONObject o, String girisAdi, String birim) {
        LinearLayout k = SiparisUrunEkrani.kutu(a, icerik, SiparisUrunEkrani.TURUNCU, SiparisUrunEkrani.TURUNCU_ZEMIN,
                (girisAdi.length() > 0 ? girisAdi.toUpperCase(new java.util.Locale("tr", "TR")) + "'YE" : "GİDECEK DEPOYA") + " SON GİRİŞ", 0, 0);
        JSONObject g = o.optJSONObject("karsiSonGiris");
        if (g == null) { SiparisUrunEkrani.not(a, k, "Son 2 yılda bu ürün girişi yok", Ui.SOLUK); return; }
        SiparisUrunEkrani.satir(a, k, SiparisUrunEkrani.tarih(g, "tarih"), Ui.miktar(g.optDouble("miktar", 0)) + " " + birim, true,
                SiparisUrunEkrani.KOYU, 18);
        boolean sevk = "sevk".equals(g.optString("tur"));
        SiparisUrunEkrani.not(a, k, (sevk ? "Sevkle · " + g.optString("kaynak") + "'dan" : "Faturayla · " + g.optString("kaynak")), Ui.SOLUK);
        JSONObject al = o.optJSONObject("karsiSonAlis");
        if (sevk) {
            android.view.View cizgi = new android.view.View(a);
            cizgi.setBackgroundColor(SiparisUrunEkrani.TURUNCU);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 1));
            lp.topMargin = Ui.dp(a, 6);
            k.addView(cizgi, lp);
            SiparisUrunEkrani.not(a, k, al == null ? "Faturalı alışı yok"
                    : "Son faturalı alış: " + SiparisUrunEkrani.tarih(al, "tarih") + " · " + Ui.miktar(al.optDouble("miktar", 0)) + " " + birim
                    + " · " + al.optString("kaynak"), SiparisUrunEkrani.TURUNCU_KOYU);
        }
    }

    private static void depolar(Activity a, LinearLayout icerik, JSONObject o, int girisDepo, String birim) {
        LinearLayout k = SiparisUrunEkrani.kutu(a, icerik, SiparisUrunEkrani.MAVI, SiparisUrunEkrani.MAVI_ZEMIN, "DEPO STOKLARI", 0, 0);
        JSONArray d = o.optJSONArray("depolar");
        int n = 0;
        // Önce gidecek depo, sonra diğerleri; kendi depo üstte ayrı gösterildiği için burada yok.
        for (int tur = 0; tur < 2; tur++) {
            for (int i = 0; d != null && i < d.length(); i++) {
                JSONObject x = d.optJSONObject(i);
                if (x == null || x.optBoolean("kendi")) continue;
                boolean hedef = x.optInt("depo") == girisDepo;
                if ((tur == 0) != hedef) continue;
                double st = x.optDouble("stok", 0);
                String ad = x.optString("ad") + (hedef ? " (gidecek depo)" : x.optBoolean("merkez") ? " (merkez depo)" : "");
                LinearLayout s = Ui.yatay(a);
                s.setGravity(Gravity.CENTER_VERTICAL);
                TextView l = Ui.yazi(a, ad, hedef ? 16 : 15, hedef);
                TextView r = Ui.yazi(a, Ui.miktar(st) + " " + birim, hedef ? 16 : 15, true);
                int renk = hedef ? VURGU_YAZI : st < 0 ? Ui.HATA : SiparisUrunEkrani.KOYU;
                l.setTextColor(hedef ? VURGU_YAZI : SiparisUrunEkrani.KOYU);
                r.setTextColor(renk);
                s.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                s.addView(r);
                if (hedef) {
                    s.setBackgroundColor(VURGU_ZEMIN);
                    int p = Ui.dp(a, 4);
                    s.setPadding(p, p, p, p);
                }
                k.addView(s, Ui.genis(a, 3));
                n++;
            }
        }
        if (n == 0) SiparisUrunEkrani.not(a, k, "Diğer depolarda stok yok", Ui.SOLUK);
    }
}
