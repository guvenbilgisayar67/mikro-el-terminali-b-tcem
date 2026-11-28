package com.butcem.terminal;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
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

import java.util.UUID;

/**
 * Kontrollü sayım: merkezin panelden atadığı ürün listesi. Yalnız bu ürünler okutulabilir (sunucu da reddeder);
 * rafta olmayan ürüne "Yok (0)" girilir. Üstte ilerleme, altta Sayılmayan / Sayılan sekmeleri. Listenin tamamı sayılmadan
 * merkeze gönderilemez. Atanan liste merkezde olduğu için bağlantı gerekir.
 */
public class KontrolluSayimActivity extends Activity {
    private static final int KOYU = Color.rgb(27, 31, 36), TURUNCU = Color.rgb(194, 65, 12), MAVI = Color.rgb(3, 105, 161),
            MAVI_ZEMIN = Color.rgb(224, 242, 254), TURUNCU_ZEMIN = Color.rgb(255, 237, 213), YESIL_ZEMIN = Color.rgb(220, 252, 231);

    private Api api;
    private Yerel yerel;
    private ToneGenerator ses;
    private LinearLayout kok, liste;
    private TextView baslik, ilerlemeYazi, urunAdi, mesaj;
    private ProgressBar ilerleme;
    private EditText barkod, adet;
    private Button ekleDugmesi, yokDugmesi, gonderDugmesi, sekmeSayilmayan, sekmeSayilan;

    private int sayimId;
    private JSONObject detay;
    private String seciliKod, seciliAd;
    private boolean sayilanSekmesi, mesgul;

    private final BroadcastReceiver tarayici = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String v = i.getStringExtra("value");
            if (v == null) v = i.getStringExtra("scannerdata");
            if (v == null) v = i.getStringExtra("barcode_string");
            if (v != null && v.trim().length() > 0 && sayimId > 0) okut(v.trim());
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        api = new Api(this);
        yerel = Yerel.al(this);
        try { ses = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100); } catch (RuntimeException e) { ses = null; }
        setTitle("Kontrollü sayım");
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        kok = Ui.dikey(this);
        int p = Ui.dp(this, 14);
        kok.setPadding(p, p, p, p);
        ScrollView s = new ScrollView(this);
        s.addView(kok);
        setContentView(s);
        sayimId = getIntent().getIntExtra("id", 0);
    }

    @Override protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter();
        f.addAction("android.intent.action.SCANRESULT");
        f.addAction("com.android.server.scannerservice.broadcast");
        registerReceiver(tarayici, f);
        if (sayimId > 0) { if (detay == null) sayimEkrani(); yenile(); } else listeyiYukle();
    }

    @Override protected void onPause() {
        super.onPause();
        unregisterReceiver(tarayici);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (ses != null) ses.release();
    }

    // ---- 1. Açık kontrollü sayımlar ----

    private void listeyiYukle() {
        kok.removeAllViews();
        final TextView t = Ui.yazi(this, "Yükleniyor…", 14, false);
        kok.addView(t);
        String yol = api.depoNo() > 0 ? "/api/sayim/kontrollu?depo=" + api.depoNo() : "/api/sayim";
        api.get(yol, new Api.Sonuc() {
            @Override public void tamam(String govde) {
                try {
                    JSONArray a = new JSONArray(govde);
                    kok.removeAllViews();
                    int n = 0;
                    for (int i = 0; i < a.length(); i++) {
                        JSONObject o = a.getJSONObject(i);
                        if (!o.optBoolean("kontrollu") || o.optInt("durum") != 0) continue;
                        kart(o);
                        n++;
                    }
                    if (n == 0) {
                        TextView x = Ui.yazi(KontrolluSayimActivity.this, "Merkezin atadığı açık sayım yok.\n\n"
                                + "Kontrollü sayımı merkez panelden ürün seçip mağazaya atar; atanınca burada görünür.", 15, false);
                        x.setTextColor(Ui.SOLUK);
                        kok.addView(x);
                    }
                } catch (Exception e) { t.setText(e.getMessage()); }
            }
            @Override public void hata(int d, String m) {
                t.setTextColor(Ui.HATA);
                t.setText(d == 0 ? "Merkeze ulaşılamıyor. Kontrollü sayım bağlantı gerektirir." : m);
            }
        });
    }

    private void kart(final JSONObject o) {
        LinearLayout k = Ui.dikey(this);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] { 0xFF0EA5E9, 0xFF0369A1 });
        g.setCornerRadius(Ui.dp(this, 14));
        k.setBackground(g);
        int p = Ui.dp(this, 14);
        k.setPadding(p, p, p, p);
        TextView ad = Ui.yazi(this, o.optString("atamaAd", o.optString("aciklama")), 19, true);
        ad.setTextColor(Color.WHITE);
        k.addView(ad);
        int sayilan = o.optInt("satirSayisi"), toplam = o.optInt("atananSayisi");
        TextView alt = Ui.yazi(this, "Depo " + o.optInt("depoNo") + " · " + tarih(o.optString("tarih")) + " · " + sayilan + " / " + toplam + " ürün sayıldı", 14, false);
        alt.setTextColor(0xDDFFFFFF);
        k.addView(alt, Ui.genis(this, 4));
        k.addView(cubuk(sayilan, toplam, Color.WHITE), Ui.genis(this, 8));
        k.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sayimId = o.optInt("id");
                detay = null;
                sayimEkrani();
                yenile();
            }
        });
        kok.addView(k, Ui.genis(this, 10));
    }

    private ProgressBar cubuk(int deger, int toplam, int renk) {
        ProgressBar c = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        c.setMax(Math.max(1, toplam));
        c.setProgress(deger);
        if (android.os.Build.VERSION.SDK_INT >= 21) c.setProgressTintList(android.content.res.ColorStateList.valueOf(renk));
        c.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 10)));
        return c;
    }

    // ---- 2. Sayım ekranı ----

    private void sayimEkrani() {
        kok.removeAllViews();
        baslik = Ui.yazi(this, "", 18, true);
        baslik.setTextColor(KOYU);
        kok.addView(baslik);
        ilerlemeYazi = Ui.yazi(this, "Yükleniyor…", 14, false);
        ilerlemeYazi.setTextColor(Ui.SOLUK);
        kok.addView(ilerlemeYazi, Ui.genis(this, 2));
        ilerleme = cubuk(0, 1, Ui.VURGU);
        kok.addView(ilerleme, Ui.genis(this, 6));

        barkod = new EditText(this);
        barkod.setHint("Barkod okutun");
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
        urunAdi = Ui.yazi(this, "", 19, true);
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
                if (enter(id, e)) { if (e == null || e.getAction() == KeyEvent.ACTION_DOWN) ekle(null); return true; }
                return false;
            }
        });
        satir.addView(adet, Ui.agirlik(this, 1, 10));
        ekleDugmesi = Ui.dugme(this, "Ekle", true);
        ekleDugmesi.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { ekle(null); } });
        satir.addView(ekleDugmesi, Ui.agirlik(this, 0, 8));
        yokDugmesi = Ui.dugme(this, "Yok (0)", false);
        yokDugmesi.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { ekle(0d); } });
        satir.addView(yokDugmesi, Ui.agirlik(this, 0, 6));
        kok.addView(satir, Ui.genis(this, 4));
        sec(null, null, null);

        mesaj = Ui.yazi(this, "", 14, true);
        kok.addView(mesaj, Ui.genis(this, 6));

        LinearLayout sekmeler = Ui.yatay(this);
        sekmeSayilmayan = Ui.dugme(this, "Sayılmayan", true);
        sekmeSayilan = Ui.dugme(this, "Sayılan", false);
        sekmeSayilmayan.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { sayilanSekmesi = false; listele(); } });
        sekmeSayilan.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { sayilanSekmesi = true; listele(); } });
        sekmeler.addView(sekmeSayilmayan, Ui.agirlik(this, 1, 0));
        sekmeler.addView(sekmeSayilan, Ui.agirlik(this, 1, 6));
        kok.addView(sekmeler, Ui.genis(this, 10));
        liste = Ui.dikey(this);
        kok.addView(liste, Ui.genis(this, 6));

        gonderDugmesi = Ui.dugme(this, "Sayımı bitir, merkeze gönder", true);
        gonderDugmesi.setEnabled(false);
        gonderDugmesi.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { gonder(); } });
        kok.addView(gonderDugmesi, Ui.genis(this, 14));
        barkod.requestFocus();
    }

    private void yenile() {
        api.get("/api/sayim/" + sayimId, new Api.Sonuc() {
            @Override public void tamam(String govde) {
                try {
                    detay = new JSONObject(govde);
                    goster();
                } catch (Exception e) { yaz(Ui.HATA, e.getMessage()); }
            }
            @Override public void hata(int d, String m) { yaz(Ui.HATA, d == 0 ? "Merkeze ulaşılamıyor. Kontrollü sayım bağlantı gerektirir." : m); }
        });
    }

    private void goster() {
        JSONObject s = detay.optJSONObject("sayim");
        if (s == null) return;
        int sayilan = detay.optJSONArray("satirlar").length(), eksik = detay.optJSONArray("sayilmayanlar").length();
        int toplam = sayilan + eksik;
        boolean acik = s.optInt("durum") == 0;
        baslik.setText(s.optString("atamaAd", s.optString("aciklama")) + " · Depo " + s.optInt("depoNo"));
        ilerlemeYazi.setText(acik ? sayilan + " / " + toplam + " sayıldı" + (eksik > 0 ? " · " + eksik + " ürün kaldı" : " · liste tam, gönderebilirsiniz")
                : "Bu sayım merkeze gönderildi; okutma yapılamaz.");
        ilerlemeYazi.setTextColor(eksik == 0 ? Ui.VURGU : Ui.SOLUK);
        ilerleme.setMax(Math.max(1, toplam));
        ilerleme.setProgress(sayilan);
        sekmeSayilmayan.setText("Sayılmayan (" + eksik + ")");
        sekmeSayilan.setText("Sayılan (" + sayilan + ")");
        barkod.setEnabled(acik);
        gonderDugmesi.setEnabled(acik && eksik == 0 && sayilan > 0 && !mesgul);
        gonderDugmesi.setText(eksik > 0 ? eksik + " ürün sayılmadı" : "Sayımı bitir, merkeze gönder");
        listele();
    }

    private void listele() {
        if (detay == null) return;
        sekmeSayilmayan.setAlpha(sayilanSekmesi ? 0.55f : 1f);
        sekmeSayilan.setAlpha(sayilanSekmesi ? 1f : 0.55f);
        liste.removeAllViews();
        JSONArray a = detay.optJSONArray(sayilanSekmesi ? "satirlar" : "sayilmayanlar");
        if (a == null || a.length() == 0) {
            TextView t = Ui.yazi(this, sayilanSekmesi ? "Henüz sayılan ürün yok." : "Hepsi sayıldı ✓", 15, !sayilanSekmesi);
            t.setTextColor(sayilanSekmesi ? Ui.SOLUK : Ui.VURGU);
            liste.addView(t);
            return;
        }
        for (int i = 0; i < a.length(); i++) {
            final JSONObject o = a.optJSONObject(i);
            LinearLayout r = Ui.yatay(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            int p = Ui.dp(this, 10);
            r.setPadding(p, p, p, p);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Ui.dp(this, 10));
            double m = o.optDouble("miktar", 0);
            g.setColor(!sayilanSekmesi ? TURUNCU_ZEMIN : m == 0 ? Color.rgb(241, 245, 249) : YESIL_ZEMIN);
            r.setBackground(g);
            TextView ad = Ui.yazi(this, o.optString("urunAdi") + "\n" + o.optString("barkod"), 15, false);
            ad.setTextColor(KOYU);
            r.addView(ad, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView sag = Ui.yazi(this, sayilanSekmesi ? (m == 0 ? "Yok (0)" : Ui.miktar(m) + " " + o.optString("birim")) : "Say ›", 16, true);
            sag.setTextColor(sayilanSekmesi ? (m == 0 ? Ui.SOLUK : Ui.VURGU) : TURUNCU);
            r.addView(sag);
            r.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    sec(o.optString("stokKodu"), o.optString("urunAdi"), o.optString("birim"));
                    if (sayilanSekmesi) yaz(Ui.SOLUK, "Eklenecek adet mevcut sayıma eklenir.");
                }
            });
            liste.addView(r, Ui.genis(this, 6));
        }
    }

    /** Okutulan barkod listedeki ürünse seçilir; değilse uyarılır (sunucu da reddeder). */
    private void okut(String kod) {
        barkod.setText("");
        if (kod.length() == 0 || detay == null) return;
        JSONObject o = listedeBul(kod);
        if (o == null) {
            Yerel.Urun u = yerel.urunBul(kod);
            if (u != null) o = listedeBul(u.kod);
        }
        if (o == null) {
            bip(false);
            sec(null, null, null);
            yaz(Ui.HATA, kod + " bu sayımın listesinde yok. Yalnız merkezin atadığı ürünler sayılır.");
            return;
        }
        sec(o.optString("stokKodu"), o.optString("urunAdi"), o.optString("birim"));
    }

    private JSONObject listedeBul(String kod) {
        for (String alan : new String[] { "sayilmayanlar", "satirlar" }) {
            JSONArray a = detay.optJSONArray(alan);
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (kod.equals(o.optString("stokKodu")) || kod.equals(o.optString("barkod"))) return o;
            }
        }
        return null;
    }

    private void sec(String kod, String ad, String birim) {
        seciliKod = kod;
        seciliAd = ad;
        boolean var = kod != null;
        ekleDugmesi.setEnabled(var);
        yokDugmesi.setEnabled(var);
        adet.setEnabled(var);
        if (!var) { urunAdi.setText("Barkod okutun ya da listeden seçin"); urunAdi.setTextColor(Ui.SOLUK); adet.setText(""); return; }
        urunAdi.setText(ad + (birim != null && birim.length() > 0 ? "  ·  " + birim : ""));
        urunAdi.setTextColor(MAVI);
        if (mesaj != null) mesaj.setText("");
        adet.setText("1");
        adet.requestFocus();
        adet.selectAll();
    }

    /** @param sabit null ise adet alanı; 0 ise "Yok (0)". */
    private void ekle(Double sabit) {
        if (seciliKod == null || mesgul) return;
        double m;
        if (sabit != null) m = sabit;
        else {
            try { m = Double.parseDouble(adet.getText().toString().trim().replace(",", ".")); } catch (NumberFormatException e) { m = -1; }
            if (m < 0 || m > 100000) { bip(false); yaz(Ui.HATA, "Geçerli bir adet girin (rafta yoksa Yok (0))."); return; }
        }
        final double miktar = m;
        final String ad = seciliAd;
        try {
            JSONObject g = new JSONObject();
            g.put("urun", seciliKod);
            g.put("miktar", miktar);
            g.put("istemciId", UUID.randomUUID().toString());
            mesgul = true;
            api.post("/api/sayim/" + sayimId + "/okut", g, new Api.Sonuc() {
                @Override public void tamam(String govde) {
                    mesgul = false;
                    bip(true);
                    double t = 0;
                    try { t = new JSONObject(govde).optDouble("miktar", 0); } catch (Exception ignored) { }
                    yaz(Ui.VURGU, miktar == 0 && t == 0 ? "✓ " + ad + ": yok (0)" : "✓ " + ad + ": +" + Ui.miktar(miktar) + " → toplam " + Ui.miktar(t));
                    sec(null, null, null);
                    barkod.requestFocus();
                    yenile();
                }
                @Override public void hata(int d, String msg) {
                    mesgul = false;
                    bip(false);
                    yaz(Ui.HATA, d == 0 ? "Merkeze ulaşılamadı, kaydedilmedi. Bağlantıyı kontrol edip tekrar deneyin." : msg);
                }
            });
        } catch (Exception e) { mesgul = false; yaz(Ui.HATA, e.getMessage()); }
    }

    private void gonder() {
        new AlertDialog.Builder(this).setTitle("Merkeze gönderilsin mi?")
                .setMessage("Sayım bitirilip patron onayına gönderilecek. Sonra okutma yapılamaz.")
                .setNegativeButton("Vazgeç", null)
                .setPositiveButton("Gönder", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface di, int w) {
                        mesgul = true;
                        gonderDugmesi.setEnabled(false);
                        api.post("/api/sayim/" + sayimId + "/gonder", new JSONObject(), new Api.Sonuc() {
                            @Override public void tamam(String govde) {
                                mesgul = false;
                                bip(true);
                                yaz(Ui.VURGU, "✓ Merkeze gönderildi. Onaylanınca Mikro'da bu ürünlerin stoğu eşitlenir.");
                                yenile();
                            }
                            @Override public void hata(int d, String m) {
                                mesgul = false;
                                bip(false);
                                yaz(Ui.HATA, d == 0 ? "Merkeze ulaşılamadı. Tekrar deneyin." : m);
                                yenile();
                            }
                        });
                    }
                }).show();
    }

    private void yaz(int renk, String m) {
        if (mesaj == null) return;
        mesaj.setTextColor(renk);
        mesaj.setText(m);
    }

    private void bip(boolean tamam) {
        if (ses == null) return;
        try { ses.startTone(tamam ? ToneGenerator.TONE_PROP_ACK : ToneGenerator.TONE_SUP_ERROR, tamam ? 120 : 600); } catch (RuntimeException ignored) { }
    }

    private static String tarih(String s) {
        return s != null && s.length() >= 10 ? s.substring(8, 10) + "." + s.substring(5, 7) + "." + s.substring(0, 4) : "";
    }

    private static boolean enter(int id, KeyEvent e) {
        return id == EditorInfo.IME_ACTION_DONE || id == EditorInfo.IME_ACTION_NEXT || id == EditorInfo.IME_ACTION_SEARCH
                || (e != null && e.getKeyCode() == KeyEvent.KEYCODE_ENTER);
    }

    @Override public boolean onOptionsItemSelected(MenuItem i) {
        if (i.getItemId() == android.R.id.home) {
            if (sayimId > 0 && getIntent().getIntExtra("id", 0) == 0) { sayimId = 0; detay = null; listeyiYukle(); }
            else finish();
        }
        return true;
    }

    @Override public void onBackPressed() {
        if (sayimId > 0 && getIntent().getIntExtra("id", 0) == 0) { sayimId = 0; detay = null; listeyiYukle(); return; }
        super.onBackPressed();
    }
}
