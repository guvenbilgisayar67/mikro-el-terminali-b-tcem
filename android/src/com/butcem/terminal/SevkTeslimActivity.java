package com.butcem.terminal;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Depolar arası sevk takibi.
 *   mod "gelen": deponuza yolda olan sevkler. Sevki açıp gelen malı okutursunuz; gönderilen / gelen / fark renkli görünür.
 *                "Teslim al": fark yoksa sevk fişi hemen Mikro'ya yazılır, fark varsa merkez onayına düşer.
 *   mod "giden": deponuzdan çıkan sevkler ve durumları; teslim alınmamış sevk geri çekilebilir.
 * Okutulan miktarlar cihazda saklanır (uygulama kapanırsa kaldığı yerden devam edilir). Bağlantı gerekir.
 */
public class SevkTeslimActivity extends Activity {
    private static final int KOYU = Color.rgb(27, 31, 36), TURUNCU = Color.rgb(194, 65, 12), MOR = Color.rgb(109, 40, 217),
            YESIL_ZEMIN = Color.rgb(220, 252, 231), TURUNCU_ZEMIN = Color.rgb(255, 237, 213), KIRMIZI_ZEMIN = Color.rgb(254, 226, 226),
            MOR_ZEMIN = Color.rgb(237, 233, 254), GRI_ZEMIN = Color.rgb(241, 245, 249);

    private Api api;
    private Yerel yerel;
    private ToneGenerator ses;
    private SharedPreferences ayar;
    private LinearLayout kok, liste;
    private TextView baslik, ilerlemeYazi, urunAdi, mesaj;
    private ProgressBar ilerleme;
    private EditText barkod, adet;
    private Button ekleDugmesi, teslimDugmesi;

    private String mod;
    private int sevkId;
    private JSONObject sevk;
    private boolean mesgul;
    private Kalem secili;
    private final Map<String, Kalem> kalemler = new LinkedHashMap<String, Kalem>();

    private static final class Kalem {
        final String kod, ad, birim, barkod;
        final double gonderilen;
        double gelen;
        Kalem(String kod, String ad, String birim, String barkod, double gonderilen) {
            this.kod = kod; this.ad = ad; this.birim = birim; this.barkod = barkod; this.gonderilen = gonderilen;
        }
    }

    private final BroadcastReceiver tarayici = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String v = i.getStringExtra("value");
            if (v == null) v = i.getStringExtra("scannerdata");
            if (v == null) v = i.getStringExtra("barcode_string");
            if (v != null && v.trim().length() > 0 && sevk != null) okut(v.trim());
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        api = new Api(this);
        yerel = Yerel.al(this);
        ayar = getSharedPreferences("sevk_teslim", MODE_PRIVATE);
        try { ses = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100); } catch (RuntimeException e) { ses = null; }
        mod = "giden".equals(getIntent().getStringExtra("mod")) ? "giden" : "gelen";
        setTitle("gelen".equals(mod) ? "Gelen sevkler" : "Gönderdiğim sevkler");
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        kok = Ui.dikey(this);
        int p = Ui.dp(this, 14);
        kok.setPadding(p, p, p, p);
        ScrollView s = new ScrollView(this);
        s.addView(kok);
        setContentView(s);
    }

    @Override protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter();
        f.addAction("android.intent.action.SCANRESULT");
        f.addAction("com.android.server.scannerservice.broadcast");
        registerReceiver(tarayici, f);
        if (sevkId == 0) listeyiYukle();
    }

    @Override protected void onPause() {
        super.onPause();
        unregisterReceiver(tarayici);
        kaydet();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (ses != null) ses.release();
    }

    // ---- 1. Sevk listesi ----

    private void listeyiYukle() {
        kok.removeAllViews();
        sevk = null;
        final TextView t = Ui.yazi(this, "Yükleniyor…", 14, false);
        kok.addView(t);
        boolean gelen = "gelen".equals(mod);
        String yol = "/api/sevk/talep?yon=" + mod + (api.depoNo() > 0 ? "&depo=" + api.depoNo() : "") + (gelen ? "&durum=yolda" : "");
        api.get(yol, new Api.Sonuc() {
            @Override public void tamam(String govde) {
                try {
                    JSONArray a = new JSONArray(govde);
                    kok.removeAllViews();
                    for (int i = 0; i < a.length(); i++) kart(a.getJSONObject(i));
                    if (a.length() == 0) {
                        TextView x = Ui.yazi(SevkTeslimActivity.this, "gelen".equals(mod)
                                ? "Deponuza yolda sevk yok.\n\nBaşka depo size sevk gönderince burada görünür; malı okutup teslim alırsınız."
                                : "Son 60 günde gönderdiğiniz sevk yok.", 15, false);
                        x.setTextColor(Ui.SOLUK);
                        kok.addView(x);
                    }
                } catch (Exception e) { t.setText(e.getMessage()); }
            }
            @Override public void hata(int d, String m) {
                t.setTextColor(Ui.HATA);
                t.setText(d == 0 ? "Merkeze ulaşılamıyor. Bu ekran bağlantı gerektirir." : m);
            }
        });
    }

    private void kart(final JSONObject o) {
        final String d = o.optString("durum");
        boolean gelen = "gelen".equals(mod);
        LinearLayout k = Ui.dikey(this);
        int p = Ui.dp(this, 14);
        k.setPadding(p, p, p, p);
        GradientDrawable g;
        if (gelen) {
            g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] { 0xFFF59E0B, 0xFFC2410C });
        } else {
            g = new GradientDrawable();
            g.setColor("islendi".equals(d) ? YESIL_ZEMIN : "fark".equals(d) ? MOR_ZEMIN : "iptal".equals(d) ? GRI_ZEMIN : TURUNCU_ZEMIN);
        }
        g.setCornerRadius(Ui.dp(this, 14));
        k.setBackground(g);
        int yazi = gelen ? Color.WHITE : KOYU;
        String karsi = gelen ? o.optInt("cikisDepo") + " · " + o.optString("cikisAdi") + " → size" : "→ " + o.optInt("girisDepo") + " · " + o.optString("girisAdi");
        TextView ad = Ui.yazi(this, "Sevk " + o.optInt("id") + "  " + karsi, 18, true);
        ad.setTextColor(yazi);
        k.addView(ad);
        String alt = o.optInt("satirSayisi") + " ürün · " + Ui.miktar(o.optDouble("gonderilen")) + " adet · gönderen " + o.optString("olusturan")
                + "\n" + zaman(o.optString("zaman")) + " · " + sure(o.optString("zaman")) + (gelen ? " yolda" : "");
        if (!gelen) alt += "\n" + durumMetni(o);
        TextView t = Ui.yazi(this, alt, 14, false);
        t.setTextColor(gelen ? 0xEEFFFFFF : Ui.SOLUK);
        k.addView(t, Ui.genis(this, 4));
        k.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if ("gelen".equals(mod)) { sevkId = o.optInt("id"); teslimEkrani(); yenile(); }
                else if ("yolda".equals(d)) geriCek(o.optInt("id"));
            }
        });
        kok.addView(k, Ui.genis(this, 10));
    }

    private static String durumMetni(JSONObject o) {
        String d = o.optString("durum");
        if ("yolda".equals(d)) return "🚚 Yolda · teslim alınmadı (geri çekmek için dokunun)";
        if ("fark".equals(d)) return "⚠ Farklı teslim alındı (" + o.optInt("farkSayisi") + " ürün) · merkez onayında";
        if ("islendi".equals(d)) return "✓ Teslim alındı, Mikro'ya işlendi · " + o.optString("mikroSeri") + " " + o.optInt("mikroSira");
        if ("iptal".equals(d)) return "✕ " + (o.isNull("aciklama") ? "İptal" : o.optString("aciklama"));
        return "Mikro'ya yazılıyor…";
    }

    private void geriCek(final int id) {
        new AlertDialog.Builder(this).setTitle("Sevk " + id + " geri çekilsin mi?")
                .setMessage("Karşı depo henüz teslim almadı. Geri çekilen sevk Mikro'ya yazılmaz, mal sizin deponuzda kalır.")
                .setNegativeButton("Vazgeç", null)
                .setPositiveButton("Geri çek", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface di, int w) {
                        try {
                            api.post("/api/sevk/talep/" + id + "/geri-cek", new JSONObject().put("sebep", ""), new Api.Sonuc() {
                                @Override public void tamam(String govde) { listeyiYukle(); }
                                @Override public void hata(int d, String m) { new AlertDialog.Builder(SevkTeslimActivity.this).setMessage(m).setPositiveButton("Tamam", null).show(); listeyiYukle(); }
                            });
                        } catch (Exception ignored) { }
                    }
                }).show();
    }

    // ---- 2. Teslim alma ----

    private void teslimEkrani() {
        kok.removeAllViews();
        kalemler.clear();
        secili = null;
        baslik = Ui.yazi(this, "Sevk " + sevkId, 18, true);
        baslik.setTextColor(KOYU);
        kok.addView(baslik);
        ilerlemeYazi = Ui.yazi(this, "Yükleniyor…", 14, false);
        ilerlemeYazi.setTextColor(Ui.SOLUK);
        kok.addView(ilerlemeYazi, Ui.genis(this, 2));
        ilerleme = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        ilerleme.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 10)));
        kok.addView(ilerleme, Ui.genis(this, 6));

        barkod = new EditText(this);
        barkod.setHint("Gelen malın barkodunu okutun");
        barkod.setSingleLine(true);
        barkod.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        barkod.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        barkod.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int id, KeyEvent e) {
                if (enter(id, e)) { if (e == null || e.getAction() == KeyEvent.ACTION_DOWN) okut(barkod.getText().toString().trim()); return true; }
                return false;
            }
        });
        kok.addView(barkod, Ui.genis(this, 10));
        urunAdi = Ui.yazi(this, "", 18, true);
        kok.addView(urunAdi, Ui.genis(this, 4));

        LinearLayout satir = Ui.yatay(this);
        satir.setGravity(Gravity.CENTER_VERTICAL);
        satir.addView(Ui.yazi(this, "Adet", 16, false));
        adet = new EditText(this);
        adet.setSingleLine(true);
        adet.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        adet.setImeOptions(EditorInfo.IME_ACTION_DONE);
        adet.setTextSize(22);
        adet.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int id, KeyEvent e) {
                if (enter(id, e)) { if (e == null || e.getAction() == KeyEvent.ACTION_DOWN) ekle(); return true; }
                return false;
            }
        });
        satir.addView(adet, Ui.agirlik(this, 1, 10));
        ekleDugmesi = Ui.dugme(this, "Ekle", true);
        ekleDugmesi.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { ekle(); } });
        satir.addView(ekleDugmesi, Ui.agirlik(this, 0, 8));
        kok.addView(satir, Ui.genis(this, 4));

        mesaj = Ui.yazi(this, "", 14, true);
        kok.addView(mesaj, Ui.genis(this, 6));

        Button hepsi = Ui.dugme(this, "Hepsi eksiksiz geldi", false);
        hepsi.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { hepsiTam(); } });
        kok.addView(hepsi, Ui.genis(this, 6));

        TextView aciklama = Ui.yazi(this, "Satıra dokunarak miktarı düzeltebilirsiniz.  Yeşil: tam · Turuncu: eksik · Kırmızı: fazla · Mor: sevkte yok", 12, false);
        aciklama.setTextColor(Ui.SOLUK);
        kok.addView(aciklama, Ui.genis(this, 10));
        liste = Ui.dikey(this);
        kok.addView(liste, Ui.genis(this, 6));

        teslimDugmesi = Ui.dugme(this, "Teslim al", true);
        teslimDugmesi.setEnabled(false);
        teslimDugmesi.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { teslimAl(); } });
        kok.addView(teslimDugmesi, Ui.genis(this, 14));
        sec(null);
        barkod.requestFocus();
    }

    private void yenile() {
        api.get("/api/sevk/talep/" + sevkId, new Api.Sonuc() {
            @Override public void tamam(String govde) {
                try {
                    JSONObject d = new JSONObject(govde);
                    sevk = d.getJSONObject("sevk");
                    kalemler.clear();
                    JSONArray a = d.getJSONArray("satirlar");
                    for (int i = 0; i < a.length(); i++) {
                        JSONObject o = a.getJSONObject(i);
                        kalemler.put(o.optString("stokKodu"), new Kalem(o.optString("stokKodu"), o.optString("urunAdi"), o.optString("birim"),
                                o.optString("barkod"), o.optDouble("miktar", 0)));
                    }
                    yukle();
                    goster();
                } catch (Exception e) { yaz(Ui.HATA, e.getMessage()); }
            }
            @Override public void hata(int d, String m) { yaz(Ui.HATA, d == 0 ? "Merkeze ulaşılamıyor. Teslim alma bağlantı gerektirir." : m); }
        });
    }

    private void goster() {
        if (sevk == null) return;
        boolean acik = "yolda".equals(sevk.optString("durum"));
        baslik.setText("Sevk " + sevkId + " · " + sevk.optInt("cikisDepo") + " " + sevk.optString("cikisAdi") + " → " + sevk.optString("girisAdi"));
        int tam = 0, gonderilen = 0, eksik = 0, fazla = 0, yeni = 0;
        for (Kalem k : kalemler.values()) {
            if (k.gonderilen > 0) gonderilen++;
            if (k.gonderilen == 0) { if (k.gelen > 0) yeni++; }
            else if (k.gelen == k.gonderilen) tam++;
            else if (k.gelen < k.gonderilen) eksik++;
            else fazla++;
        }
        ilerleme.setMax(Math.max(1, gonderilen));
        ilerleme.setProgress(tam);
        if (!acik) ilerlemeYazi.setText("Bu sevk artık yolda değil (" + sevk.optString("durum") + ").");
        else ilerlemeYazi.setText(tam + " / " + gonderilen + " ürün tam" + (eksik > 0 ? " · " + eksik + " eksik" : "") + (fazla > 0 ? " · " + fazla + " fazla" : "")
                + (yeni > 0 ? " · " + yeni + " sevkte yok" : ""));
        ilerlemeYazi.setTextColor(tam == gonderilen && fazla == 0 && yeni == 0 ? Ui.VURGU : Ui.SOLUK);
        barkod.setEnabled(acik);
        boolean okunan = false;
        for (Kalem k : kalemler.values()) if (k.gelen > 0) okunan = true;
        teslimDugmesi.setEnabled(acik && okunan && !mesgul);
        teslimDugmesi.setText(eksik + fazla + yeni == 0 ? "Teslim al, Mikro'ya yaz" : "Teslim al (farklı, merkez onayına)");
        listele();
    }

    private void listele() {
        liste.removeAllViews();
        // Önce eksik / fazla olanlar, en sonda tamamlananlar.
        List<Kalem> sirali = new ArrayList<Kalem>();
        for (Kalem k : kalemler.values()) if (k.gelen != k.gonderilen) sirali.add(k);
        for (Kalem k : kalemler.values()) if (k.gelen == k.gonderilen) sirali.add(k);
        for (final Kalem k : sirali) {
            LinearLayout r = Ui.yatay(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            int p = Ui.dp(this, 10);
            r.setPadding(p, p, p, p);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Ui.dp(this, 10));
            boolean yeni = k.gonderilen == 0, tam = k.gelen == k.gonderilen, az = k.gelen < k.gonderilen;
            g.setColor(yeni ? MOR_ZEMIN : tam ? YESIL_ZEMIN : k.gelen == 0 ? GRI_ZEMIN : az ? TURUNCU_ZEMIN : KIRMIZI_ZEMIN);
            r.setBackground(g);
            TextView ad = Ui.yazi(this, k.ad + "\n" + k.barkod + (yeni ? " · sevkte yok" : ""), 15, false);
            ad.setTextColor(KOYU);
            r.addView(ad, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            double fark = k.gelen - k.gonderilen;
            TextView sag = Ui.yazi(this, "Gön. " + Ui.miktar(k.gonderilen) + "\nGelen " + Ui.miktar(k.gelen)
                    + (tam ? "  ✓" : "\n" + (fark > 0 ? "+" : "") + Ui.miktar(fark)), 14, true);
            sag.setGravity(Gravity.RIGHT);
            sag.setTextColor(yeni ? MOR : tam ? Ui.VURGU : az ? TURUNCU : Ui.HATA);
            r.addView(sag);
            r.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { miktarSor(k); } });
            liste.addView(r, Ui.genis(this, 6));
        }
    }

    /** Okutulan barkod sevkteki ürünse seçilir; değilse ürün bulunup "sevkte yok" olarak eklenir. */
    private void okut(final String kod) {
        barkod.setText("");
        if (kod.length() == 0 || sevk == null) return;
        Kalem k = bul(kod);
        if (k == null) {
            Yerel.Urun u = yerel.urunBul(kod);
            if (u != null) k = kalemler.get(u.kod);
        }
        if (k != null) { sec(k); return; }
        yaz(Ui.SOLUK, "Aranıyor…");
        api.get("/api/sevk/urun?k=" + kodla(kod), new Api.Sonuc() {
            @Override public void tamam(String govde) {
                try {
                    JSONObject u = new JSONObject(govde);
                    Kalem x = kalemler.get(u.optString("kod"));
                    if (x == null) {
                        x = new Kalem(u.optString("kod"), u.optString("ad"), u.optString("birim"), kod, 0);
                        kalemler.put(x.kod, x);
                        bip(false);
                        yaz(MOR, "Bu ürün sevkte yok. Geldiyse miktarını girin; merkez onayına düşer.");
                    }
                    sec(x);
                } catch (Exception e) { yaz(Ui.HATA, e.getMessage()); }
            }
            @Override public void hata(int d, String m) { bip(false); yaz(Ui.HATA, kod + ": " + m); }
        });
    }

    private Kalem bul(String kod) {
        for (Kalem k : kalemler.values()) if (kod.equals(k.kod) || kod.equals(k.barkod)) return k;
        return null;
    }

    private void sec(Kalem k) {
        secili = k;
        boolean var = k != null;
        ekleDugmesi.setEnabled(var);
        adet.setEnabled(var);
        if (!var) { urunAdi.setText("Barkod okutun ya da listeden seçin"); urunAdi.setTextColor(Ui.SOLUK); adet.setText(""); return; }
        urunAdi.setText(k.ad + "  ·  gönderilen " + Ui.miktar(k.gonderilen) + " " + k.birim);
        urunAdi.setTextColor(Color.rgb(3, 105, 161));
        adet.setText("1");
        adet.requestFocus();
        adet.selectAll();
    }

    private void ekle() {
        if (secili == null) return;
        double m;
        try { m = Double.parseDouble(adet.getText().toString().trim().replace(",", ".")); } catch (NumberFormatException e) { m = -1; }
        if (m <= 0 || m > 100000) { bip(false); yaz(Ui.HATA, "Geçerli bir adet girin."); return; }
        secili.gelen += m;
        boolean fazla = secili.gelen > secili.gonderilen;
        bip(!fazla);
        yaz(fazla ? Ui.HATA : Ui.VURGU, (fazla ? "⚠ Gönderilenden fazla: " : "✓ ") + secili.ad + ": " + Ui.miktar(secili.gelen) + " / " + Ui.miktar(secili.gonderilen));
        sec(null);
        kaydet();
        goster();
        barkod.requestFocus();
    }

    private void miktarSor(final Kalem k) {
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setText(Ui.miktar(k.gelen).replace(".", "").replace(",", "."));
        e.selectAll();
        new AlertDialog.Builder(this).setTitle(k.ad).setMessage("Gelen miktar (gönderilen " + Ui.miktar(k.gonderilen) + " " + k.birim + ")").setView(e)
                .setPositiveButton("Tamam", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try {
                            double m = Double.parseDouble(e.getText().toString().replace(",", "."));
                            if (m < 0) return;
                            k.gelen = m;
                            if (k.gonderilen == 0 && m == 0) kalemler.remove(k.kod);
                            kaydet();
                            goster();
                        } catch (NumberFormatException ex) { yaz(Ui.HATA, "Geçerli bir miktar girin."); }
                    }
                })
                .setNeutralButton("Gelmedi (0)", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        k.gelen = 0;
                        if (k.gonderilen == 0) kalemler.remove(k.kod);
                        kaydet();
                        goster();
                    }
                })
                .setNegativeButton("Vazgeç", null).show();
    }

    private void hepsiTam() {
        new AlertDialog.Builder(this).setTitle("Hepsi eksiksiz geldi mi?")
                .setMessage("Okutulmayan tüm ürünlerin gelen miktarı gönderilen miktar yapılacak. Sayarak teslim almanız önerilir.")
                .setNegativeButton("Vazgeç", null)
                .setPositiveButton("Evet, eksiksiz", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface di, int w) {
                        for (Kalem k : kalemler.values()) if (k.gelen == 0) k.gelen = k.gonderilen;
                        kaydet();
                        goster();
                    }
                }).show();
    }

    private void teslimAl() {
        int eksik = 0, fazla = 0;
        for (Kalem k : kalemler.values()) { if (k.gelen < k.gonderilen) eksik++; else if (k.gelen > k.gonderilen) fazla++; }
        String m = eksik + fazla == 0
                ? "Tüm ürünler gönderildiği gibi geldi. Sevk fişi şimdi Mikro'ya yazılacak."
                : (eksik > 0 ? eksik + " ürün eksik" : "") + (eksik > 0 && fazla > 0 ? ", " : "") + (fazla > 0 ? fazla + " ürün fazla / sevkte yok" : "")
                + ". Sevk merkezin onayına gidecek; merkez onaylayınca Mikro'ya yazılır.";
        new AlertDialog.Builder(this).setTitle("Teslim alınsın mı?").setMessage(m + "\n\nTeslimden sonra okutma yapılamaz.")
                .setNegativeButton("Vazgeç", null)
                .setPositiveButton("Teslim al", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface di, int w) { gonder(); }
                }).show();
    }

    private void gonder() {
        try {
            JSONArray a = new JSONArray();
            for (Kalem k : kalemler.values()) if (k.gelen > 0) a.put(new JSONObject().put("urun", k.kod).put("miktar", k.gelen));
            mesgul = true;
            teslimDugmesi.setEnabled(false);
            yaz(Ui.SOLUK, "Gönderiliyor…");
            api.post("/api/sevk/talep/" + sevkId + "/teslim", new JSONObject().put("satirlar", a), new Api.Sonuc() {
                @Override public void tamam(String govde) {
                    mesgul = false;
                    ayar.edit().remove("s" + sevkId).apply();
                    bip(true);
                    String metin;
                    try {
                        JSONObject r = new JSONObject(govde);
                        metin = "islendi".equals(r.optString("durum"))
                                ? "✓ Teslim alındı. Mikro'ya sevk fişi yazıldı: " + r.optString("mikroSeri") + " " + r.optInt("mikroSira")
                                : "✓ Teslim alındı. " + r.optInt("farkSayisi") + " üründe fark var; merkez onaylayınca Mikro'ya yazılacak.";
                    } catch (Exception e) { metin = "✓ Teslim alındı."; }
                    new AlertDialog.Builder(SevkTeslimActivity.this).setMessage(metin).setCancelable(false)
                            .setPositiveButton("Tamam", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int w) { sevkId = 0; listeyiYukle(); }
                            }).show();
                }
                @Override public void hata(int d, String m) {
                    mesgul = false;
                    bip(false);
                    yaz(Ui.HATA, d == 0 ? "Merkeze ulaşılamadı. Okuttuklarınız cihazda duruyor; bağlantı gelince tekrar deneyin." : m);
                    goster();
                }
            });
        } catch (Exception e) { mesgul = false; yaz(Ui.HATA, e.getMessage()); }
    }

    // ---- Cihazda saklama: okutulan miktarlar sevk numarasıyla ----

    private void kaydet() {
        if (sevkId == 0 || sevk == null) return;
        try {
            JSONArray a = new JSONArray();
            for (Kalem k : kalemler.values())
                if (k.gelen > 0 || k.gonderilen == 0)
                    a.put(new JSONObject().put("kod", k.kod).put("ad", k.ad).put("birim", k.birim).put("barkod", k.barkod)
                            .put("gonderilen", k.gonderilen).put("gelen", k.gelen));
            ayar.edit().putString("s" + sevkId, a.toString()).apply();
        } catch (Exception ignored) { }
    }

    private void yukle() {
        try {
            JSONArray a = new JSONArray(ayar.getString("s" + sevkId, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Kalem k = kalemler.get(o.optString("kod"));
                if (k == null) {
                    k = new Kalem(o.optString("kod"), o.optString("ad"), o.optString("birim"), o.optString("barkod"), 0);
                    kalemler.put(k.kod, k);
                }
                k.gelen = o.optDouble("gelen", 0);
            }
            if (a.length() > 0) yaz(Ui.SOLUK, "Daha önce okuttuklarınız geri yüklendi.");
        } catch (Exception ignored) { }
    }

    // ---- yardımcılar ----

    private void yaz(int renk, String m) {
        if (mesaj == null) return;
        mesaj.setTextColor(renk);
        mesaj.setText(m);
    }

    private void bip(boolean tamam) {
        if (ses == null) return;
        try { ses.startTone(tamam ? ToneGenerator.TONE_PROP_ACK : ToneGenerator.TONE_SUP_ERROR, tamam ? 120 : 600); } catch (RuntimeException ignored) { }
    }

    private static String zaman(String s) {
        return s != null && s.length() >= 16 ? s.substring(8, 10) + "." + s.substring(5, 7) + " " + s.substring(11, 16) : "";
    }

    /** Gönderimden bu yana geçen süre: "2 sa 15 dk". */
    private static String sure(String s) {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US);
            long dk = (System.currentTimeMillis() - f.parse(s.substring(0, 19)).getTime()) / 60000;
            if (dk < 0) dk = 0;
            if (dk < 60) return dk + " dk";
            if (dk < 60 * 24) return (dk / 60) + " sa " + (dk % 60) + " dk";
            return (dk / (60 * 24)) + " gün " + ((dk / 60) % 24) + " sa";
        } catch (Exception e) { return ""; }
    }

    private static boolean enter(int id, KeyEvent e) {
        return id == EditorInfo.IME_ACTION_DONE || id == EditorInfo.IME_ACTION_NEXT || id == EditorInfo.IME_ACTION_SEARCH
                || (e != null && e.getKeyCode() == KeyEvent.KEYCODE_ENTER);
    }

    private static String kodla(String s) {
        try { return URLEncoder.encode(s, "UTF-8").replace("+", "%20"); } catch (Exception e) { return s; }
    }

    private void geri() {
        if (sevkId > 0) { kaydet(); sevkId = 0; listeyiYukle(); } else finish();
    }

    @Override public boolean onOptionsItemSelected(MenuItem i) {
        if (i.getItemId() == android.R.id.home) geri();
        return true;
    }

    @Override public void onBackPressed() { geri(); }
}
