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
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Planlı toptan alış irsaliyesi: tedarikçiye verilmiş açık siparişlere karşı mal kabul.
 * 1) tedarikçi, depo ve irsaliye no; 2) açık siparişlerden biri ya da birkaçı seçilir; 3) ürünler okutulur, her satırda
 * sipariş (kalan) / gelen / fark renkli görünür. Siparişte olmayan ürün sorulup eklenir. Gönderilen irsaliye Mikro'ya
 * yazılmaz, merkez onayına düşer; merkez onaylayınca satırlar siparişe bağlanarak Mikro'ya yazılır.
 * Sipariş listesi merkezden geldiği için başlarken bağlantı gerekir; gönderim bağlantı yoksa cihazda bekler.
 */
public class PlanliIrsaliyeActivity extends Activity implements Kuyruk.Dinleyici {
    static final String TUR = "alis_irs_planli";
    private static final int KOYU = Color.rgb(27, 31, 36), TAM = Color.rgb(220, 252, 231), EKSIK = Color.rgb(255, 237, 213),
            FAZLA = Color.rgb(254, 226, 226), YENI = Color.rgb(237, 233, 254), MOR = Color.rgb(91, 33, 182);

    private Api api;
    private Yerel yerel;
    private ToneGenerator ses;
    private LinearLayout kok;
    private TextView durum, mesaj, ozet, dipYazi;
    private EditText belgeNo, barkod;
    private Spinner depoSecim;
    private final List<Integer> depoNolari = new ArrayList<Integer>();
    private FotoAlani foto;
    private Button gonderDugmesi;
    private ProgressBar ilerleme;
    private LinearLayout satirlar;

    private String cariKod, cariAdi;
    private int depo;
    private final List<String[]> secilenSiparisler = new ArrayList<String[]>();
    /** Stok kodu → kalem (sipariş satırları ürün bazında toplanır). */
    private final Map<String, Kalem> kalemler = new LinkedHashMap<String, Kalem>();
    private boolean malKabul, gonderiliyor;

    private static final class Kalem {
        String kod, barkod, ad, birim;
        double siparis, gelen, fiyat;
        boolean siparisteYok;
    }

    private final BroadcastReceiver tarayici = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String v = i.getStringExtra("value");
            if (v == null) v = i.getStringExtra("scannerdata");
            if (v == null) v = i.getStringExtra("barcode_string");
            if (v != null && v.trim().length() > 0 && malKabul) okut(v.trim());
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        api = new Api(this);
        yerel = Yerel.al(this);
        try { ses = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100); } catch (RuntimeException e) { ses = null; }
        setTitle("Planlı toptan alış irsaliyesi");
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        kok = Ui.dikey(this);
        int p = Ui.dp(this, 14);
        kok.setPadding(p, p, p, p);
        ScrollView s = new ScrollView(this);
        s.addView(kok);
        setContentView(s);
        foto = new FotoAlani(this);
        baslikEkrani();
    }

    @Override protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter();
        f.addAction("android.intent.action.SCANRESULT");
        f.addAction("com.android.server.scannerservice.broadcast");
        registerReceiver(tarayici, f);
        Kuyruk.baslat(this, this);
    }

    @Override protected void onPause() {
        super.onPause();
        unregisterReceiver(tarayici);
        Kuyruk.durdur(this);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (isFinishing()) foto.sil();
        if (ses != null) ses.release();
    }

    @Override public void degisti(String bilgi) { if (durum != null) durum.setText(Kuyruk.durumMetni(this)); }

    // ---- 1. Tedarikçi, depo, irsaliye no, açık siparişler ----

    private void baslikEkrani() {
        malKabul = false;
        kok.removeAllViews();
        durum = Ui.yazi(this, Kuyruk.durumMetni(this), 12, false);
        durum.setTextColor(Ui.SOLUK);
        kok.addView(durum);

        final Button cari = Ui.dugme(this, cariAdi == null ? "Tedarikçi seçin" : cariAdi, cariAdi == null);
        cari.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                CariSecici.ac(PlanliIrsaliyeActivity.this, "Tedarikçi", new CariSecici.Secildi() {
                    @Override public void sec(String kod, String unvan) {
                        cariKod = kod;
                        cariAdi = unvan;
                        secilenSiparisler.clear();
                        baslikEkrani();
                    }
                });
            }
        });
        kok.addView(cari, Ui.genis(this, 8));

        kok.addView(Ui.yazi(this, "Teslim alan depo", 13, false), Ui.genis(this, 10));
        depoSecim = new Spinner(this);
        kok.addView(depoSecim);
        depolariYukle();

        kok.addView(Ui.yazi(this, "İrsaliye no (tedarikçinin)", 13, false), Ui.genis(this, 10));
        String eski = belgeNo == null ? "" : belgeNo.getText().toString();
        belgeNo = new EditText(this);
        belgeNo.setSingleLine(true);
        belgeNo.setText(eski);
        kok.addView(belgeNo);

        mesaj = Ui.yazi(this, "", 14, true);
        kok.addView(mesaj, Ui.genis(this, 8));
        satirlar = Ui.dikey(this);
        kok.addView(satirlar, Ui.genis(this, 6));
        if (cariKod == null) yaz(Ui.SOLUK, "Önce tedarikçiyi seçin; ona verilmiş açık siparişler listelenir.");
    }

    private void depolariYukle() {
        api.get("/api/depolar", new Api.Sonuc() {
            @Override public void tamam(String govde) {
                try {
                    JSONArray a = new JSONArray(govde);
                    List<String> adlar = new ArrayList<String>();
                    depoNolari.clear();
                    int sec = 0;
                    for (int i = 0; i < a.length(); i++) {
                        JSONObject d = a.getJSONObject(i);
                        if (api.depoNo() > 0 && d.optInt("no") != api.depoNo()) continue;
                        if (d.optInt("no") == depo) sec = depoNolari.size();
                        depoNolari.add(d.optInt("no"));
                        adlar.add(d.optInt("no") + " · " + d.optString("ad").trim());
                    }
                    depoSecim.setAdapter(new ArrayAdapter<String>(PlanliIrsaliyeActivity.this, android.R.layout.simple_spinner_dropdown_item, adlar));
                    depoSecim.setSelection(sec);
                    depoSecim.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                        @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                            int yeni = depoNolari.get(pos);
                            if (yeni != depo) { depo = yeni; secilenSiparisler.clear(); }
                            siparisleriYukle();
                        }
                        @Override public void onNothingSelected(android.widget.AdapterView<?> p) { }
                    });
                } catch (Exception e) { yaz(Ui.HATA, e.getMessage()); }
            }
            @Override public void hata(int d, String m) { yaz(Ui.HATA, d == 0 ? "Merkeze ulaşılamıyor. Planlı irsaliyeye başlamak için bağlantı gerekir." : m); }
        });
    }

    private void siparisleriYukle() {
        if (cariKod == null || depo == 0) return;
        yaz(Ui.SOLUK, "Açık siparişler yükleniyor…");
        api.get("/api/alis-irsaliye-talep/siparisler?cari=" + EvrakActivity.kodla(cariKod) + "&depo=" + depo, new Api.Sonuc() {
            @Override public void tamam(String govde) {
                try {
                    JSONArray a = new JSONArray(govde);
                    satirlar.removeAllViews();
                    if (a.length() == 0) {
                        yaz(Ui.HATA, "Bu tedarikçinin bu depoya açık siparişi yok. Siparişsiz mal için Plansız toptan alış irsaliyesini kullanın.");
                        return;
                    }
                    yaz(KOYU, "Bu tedarikçiye açık siparişler (gelen mal hangisine aitse işaretleyin):");
                    for (int i = 0; i < a.length(); i++) siparisKarti(a.getJSONObject(i));
                    Button basla = Ui.dugme(PlanliIrsaliyeActivity.this, "Seçili siparişlerle mal kabule başla ➜", true);
                    basla.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { malKabulBasla(); } });
                    satirlar.addView(basla, Ui.genis(PlanliIrsaliyeActivity.this, 12));
                } catch (Exception e) { yaz(Ui.HATA, e.getMessage()); }
            }
            @Override public void hata(int d, String m) { yaz(Ui.HATA, d == 0 ? "Merkeze ulaşılamıyor. Sipariş listesi için bağlantı gerekir." : m); }
        });
    }

    private void siparisKarti(JSONObject o) {
        final String seri = o.optString("seri"), sira = String.valueOf(o.optInt("sira"));
        LinearLayout k = Ui.yatay(this);
        k.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(Ui.dp(this, 12));
        g.setColor(Color.WHITE);
        g.setStroke(Ui.dp(this, 1), Color.rgb(203, 213, 225));
        k.setBackground(g);
        int p = Ui.dp(this, 10);
        k.setPadding(p, p, p, p);
        final CheckBox c = new CheckBox(this);
        for (String[] x : secilenSiparisler) if (x[0].equals(seri) && x[1].equals(sira)) c.setChecked(true);
        k.addView(c);
        double gelen = o.optDouble("teslim", 0);
        TextView t = Ui.yazi(this, seri + " " + sira + " · " + tarih(o.optString("tarih")) + "\n" + o.optInt("kalem") + " kalem · "
                + Ui.miktar(o.optDouble("miktar", 0)) + " sipariş · " + Ui.miktar(gelen) + " geldi · " + Ui.miktar(o.optDouble("kalan", 0)) + " kaldı"
                + "\n" + (gelen > 0 ? "Kısmi geldi" : "Hiç gelmedi"), 14, false);
        t.setTextColor(KOYU);
        k.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        c.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean secili) {
                for (int i = secilenSiparisler.size() - 1; i >= 0; i--)
                    if (secilenSiparisler.get(i)[0].equals(seri) && secilenSiparisler.get(i)[1].equals(sira)) secilenSiparisler.remove(i);
                if (secili) secilenSiparisler.add(new String[] { seri, sira });
            }
        });
        k.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { c.toggle(); } });
        satirlar.addView(k, Ui.genis(this, 8));
    }

    private void malKabulBasla() {
        if (secilenSiparisler.isEmpty()) { yaz(Ui.HATA, "En az bir sipariş işaretleyin."); return; }
        if (belgeNo.getText().toString().trim().length() == 0) { yaz(Ui.HATA, "Tedarikçinin irsaliye numarasını yazın."); belgeNo.requestFocus(); return; }
        StringBuilder q = new StringBuilder("/api/alis-irsaliye-talep/siparis-satirlari?cari=" + EvrakActivity.kodla(cariKod) + "&depo=" + depo);
        for (String[] x : secilenSiparisler) q.append("&siparis=").append(EvrakActivity.kodla(x[0] + "|" + x[1]));
        yaz(Ui.SOLUK, "Sipariş satırları yükleniyor…");
        api.get(q.toString(), new Api.Sonuc() {
            @Override public void tamam(String govde) {
                try {
                    JSONArray a = new JSONArray(govde);
                    kalemler.clear();
                    for (int i = 0; i < a.length(); i++) {
                        JSONObject o = a.getJSONObject(i);
                        String kod = o.optString("stokKodu");
                        Kalem k = kalemler.get(kod);
                        if (k == null) {
                            k = new Kalem();
                            k.kod = kod; k.barkod = o.optString("barkod"); k.ad = o.optString("urunAdi"); k.birim = o.optString("birim");
                            k.fiyat = o.optDouble("fiyat", 0);
                            kalemler.put(kod, k);
                        }
                        k.siparis += o.optDouble("kalan", 0);
                        if (k.fiyat <= 0) k.fiyat = o.optDouble("fiyat", 0);
                    }
                    malKabulEkrani();
                } catch (Exception e) { yaz(Ui.HATA, e.getMessage()); }
            }
            @Override public void hata(int d, String m) { yaz(Ui.HATA, d == 0 ? "Merkeze ulaşılamıyor." : m); }
        });
    }

    // ---- 2. Mal kabul ----

    private void malKabulEkrani() {
        malKabul = true;
        kok.removeAllViews();
        durum = Ui.yazi(this, Kuyruk.durumMetni(this), 12, false);
        durum.setTextColor(Ui.SOLUK);
        kok.addView(durum);
        StringBuilder sip = new StringBuilder();
        for (String[] x : secilenSiparisler) sip.append(sip.length() > 0 ? ", " : "").append(x[0]).append(" ").append(x[1]);
        TextView b = Ui.yazi(this, cariAdi + "\nİrsaliye no " + belgeNo.getText().toString().trim() + " · sipariş " + sip, 15, true);
        b.setTextColor(KOYU);
        kok.addView(b);
        ilerleme = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        kok.addView(ilerleme, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 12)));
        ozet = Ui.yazi(this, "", 13, false);
        ozet.setTextColor(Ui.SOLUK);
        kok.addView(ozet);
        // Fotoğraf üstte: irsaliye kâğıdı ürünlerden önce çekilebilsin; merkezde onay ekranında "📷 Fotoğraf" ile görünür.
        if (foto.gorunum().getParent() != null) ((ViewGroup) foto.gorunum().getParent()).removeView(foto.gorunum());
        kok.addView(foto.gorunum(), Ui.genis(this, 8));

        LinearLayout giris = Ui.yatay(this);
        barkod = new EditText(this);
        barkod.setHint("Barkod okutun");
        barkod.setSingleLine(true);
        barkod.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        barkod.setImeOptions(EditorInfo.IME_ACTION_DONE);
        barkod.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int id, KeyEvent e) {
                boolean enter = id == EditorInfo.IME_ACTION_DONE || (e != null && e.getKeyCode() == KeyEvent.KEYCODE_ENTER);
                if (enter) { if (e == null || e.getAction() == KeyEvent.ACTION_DOWN) okut(barkod.getText().toString().trim()); return true; }
                return false;
            }
        });
        giris.addView(barkod, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button ekle = Ui.dugme(this, "Ekle", true);
        ekle.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { okut(barkod.getText().toString().trim()); } });
        giris.addView(ekle, Ui.agirlik(this, 0, 6));
        kok.addView(giris, Ui.genis(this, 8));

        mesaj = Ui.yazi(this, "", 14, true);
        kok.addView(mesaj, Ui.genis(this, 6));

        LinearLayout baslik = satir("ÜRÜN", "KALAN", "GELEN", "FARK", Color.rgb(248, 250, 252), Ui.SOLUK, true);
        kok.addView(baslik, Ui.genis(this, 8));
        satirlar = Ui.dikey(this);
        kok.addView(satirlar);
        // Dip toplam kutusu: satır sayısı ve gelen / sipariş miktarı.
        LinearLayout dip = Ui.dikey(this);
        android.graphics.drawable.GradientDrawable dz = Ui.kart(this);
        dz.setColor(0xFFEAF5EF);
        dz.setStroke(Ui.dp(this, 2), Ui.VURGU);
        dip.setBackground(dz);
        int dp10 = Ui.dp(this, 10);
        dip.setPadding(dp10, dp10, dp10, dp10);
        dipYazi = Ui.yazi(this, "", 16, true);
        dipYazi.setTextColor(KOYU);
        dip.addView(dipYazi);
        kok.addView(dip, Ui.genis(this, 8));
        gonderDugmesi = Ui.dugme(this, "Merkeze onaya gönder", true);
        gonderDugmesi.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { gonderSor(); } });
        kok.addView(gonderDugmesi, Ui.genis(this, 12));
        listele();
        barkod.requestFocus();
    }

    private LinearLayout satir(String ad, String a, String b, String c, int zemin, int renk, boolean kalin) {
        LinearLayout s = Ui.yatay(this);
        s.setGravity(Gravity.CENTER_VERTICAL);
        if (kalin) s.setBackgroundColor(zemin);
        else {
            // Okutulan satır çerçeveli kart: satırlar birbirinden belirgin ayrılır.
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setColor(zemin);
            g.setCornerRadius(Ui.dp(this, 8));
            g.setStroke(Ui.dp(this, 1), zemin == Color.WHITE ? Color.rgb(203, 213, 225) : renk);
            s.setBackground(g);
        }
        int p = Ui.dp(this, 8);
        s.setPadding(p, p, p, p);
        TextView t = Ui.yazi(this, ad, kalin ? 11 : 14, kalin);
        t.setTextColor(kalin ? renk : KOYU);
        s.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        for (String x : new String[] { a, b, c }) {
            TextView v = Ui.yazi(this, x, kalin ? 11 : 14, kalin || x == c);
            v.setGravity(Gravity.END);
            v.setTextColor(x == c && !kalin ? renk : kalin ? renk : KOYU);
            s.addView(v, new LinearLayout.LayoutParams(Ui.dp(this, 52), ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return s;
    }

    private void listele() {
        satirlar.removeAllViews();
        int okunan = 0, siparisli = 0;
        double toplam = 0;
        // Önce okutulanlar (son okunan üstte değil, sipariş sırası korunur), sonra bekleyenler.
        for (int tur = 0; tur < 2; tur++) {
            for (final Kalem k : kalemler.values()) {
                if ((tur == 0) != (k.gelen > 0)) continue;
                if (!k.siparisteYok) siparisli++;
                if (k.gelen > 0 && !k.siparisteYok) okunan++;
                toplam += k.gelen * k.fiyat;
                double fark = k.gelen - k.siparis;
                int zemin, renk;
                String f;
                if (k.siparisteYok) { zemin = YENI; renk = MOR; f = "yeni"; }
                else if (k.gelen == 0) { zemin = Color.WHITE; renk = Ui.SOLUK; f = "bekl."; }
                else if (Math.abs(fark) < 0.0005) { zemin = TAM; renk = Ui.VURGU; f = "✓"; }
                else if (fark < 0) { zemin = EKSIK; renk = Color.rgb(194, 65, 12); f = Ui.miktar(fark); }
                else { zemin = FAZLA; renk = Ui.HATA; f = "+" + Ui.miktar(fark); }
                LinearLayout s = satir(k.ad, k.siparisteYok ? "0" : Ui.miktar(k.siparis), k.gelen > 0 ? Ui.miktar(k.gelen) : "–", f, zemin, renk, false);
                s.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { duzelt(k); } });
                satirlar.addView(s, Ui.genis(this, 4));
            }
        }
        int satirSay = 0;
        double gelenTop = 0, sipTop = 0;
        for (Kalem k : kalemler.values()) {
            if (k.gelen > 0) { satirSay++; gelenTop += k.gelen; }
            if (!k.siparisteYok) sipTop += k.siparis;
        }
        dipYazi.setText("Toplam satır: " + satirSay + " (sipariş " + siparisli + " kalem)"
                + "\nToplam girilen miktar: " + Ui.miktar(gelenTop) + "  ·  sipariş: " + Ui.miktar(sipTop)
                + "\nTutar ~" + Ui.para(toplam) + " ₺");
        ilerleme.setMax(Math.max(1, siparisli));
        ilerleme.setProgress(okunan);
        ozet.setText(okunan + " / " + siparisli + " kalem okutuldu · " + (siparisli - okunan) + " kalem bekliyor · tutar ~" + Ui.para(toplam) + " ₺");
        boolean bos = true;
        for (Kalem k : kalemler.values()) if (k.gelen > 0) bos = false;
        gonderDugmesi.setEnabled(!bos && !gonderiliyor);
    }

    private void okut(String kod) {
        barkod.setText("");
        if (kod.length() == 0) return;
        Kalem k = bul(kod);
        if (k == null) {
            Yerel.Urun u = yerel.urunBul(kod);
            if (u != null) k = kalemler.get(u.kod);
            if (k == null) { siparisteYok(kod, u); return; }
        }
        miktarSor(k, null);
    }

    private Kalem bul(String kod) {
        Kalem k = kalemler.get(kod);
        if (k != null) return k;
        for (Kalem x : kalemler.values()) if (kod.equals(x.barkod)) return x;
        return null;
    }

    private void miktarSor(final Kalem k, String ek) {
        double kalan = Math.max(0, k.siparis - k.gelen);
        MiktarPenceresi.sor(this, k.ad, k.birim, k.gelen,
                (k.siparisteYok ? "Siparişte yok" : "Sipariş kalanı " + Ui.miktar(k.siparis) + " · daha " + Ui.miktar(kalan) + " bekleniyor")
                        + (ek == null ? "" : "\n" + ek), new MiktarPenceresi.Sonuc() {
            @Override public void ekle(double m) {
                k.gelen += m;
                bip(true);
                double fark = k.gelen - k.siparis;
                yaz(k.siparisteYok ? MOR : fark > 0.0005 ? Ui.HATA : Ui.VURGU, "+" + Ui.miktar(m) + " " + k.ad
                        + (k.siparisteYok ? " (siparişte yok)" : fark > 0.0005 ? " · siparişten " + Ui.miktar(fark) + " fazla" : ""));
                listele();
                barkod.requestFocus();
            }
            @Override public void vazgec() { barkod.requestFocus(); }
            @Override public void barkod(String b) { okut(b); }
        });
    }

    private void siparisteYok(final String kod, final Yerel.Urun yerelUrun) {
        bip(false);
        if (yerelUrun != null) { sorVeEkle(yerelUrun.kod, yerelUrun.ad, yerelUrun.birim, kod); return; }
        api.get("/api/fatura/urun?k=" + EvrakActivity.kodla(kod), new Api.Sonuc() {
            @Override public void tamam(String govde) {
                try {
                    JSONObject u = new JSONObject(govde);
                    sorVeEkle(u.optString("kod"), u.optString("ad"), u.optString("birim"), kod);
                } catch (Exception e) { yaz(Ui.HATA, e.getMessage()); }
            }
            @Override public void hata(int d, String m) { yaz(Ui.HATA, d == 0 ? kod + " ürün listesinde yok ve merkeze ulaşılamıyor." : kod + ": " + m); }
        });
    }

    private void sorVeEkle(final String kod, final String ad, final String birim, final String barkodNo) {
        Kalem var = kalemler.get(kod);
        if (var != null) { miktarSor(var, null); return; }
        new AlertDialog.Builder(this).setTitle("Siparişte yok")
                .setMessage(ad + "\n\nBu ürün seçili siparişlerde yok. Yine de irsaliyeye eklensin mi? Merkez onayda ayrıca görür.")
                .setNegativeButton("Hayır", null)
                .setPositiveButton("Ekle", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        Kalem k = new Kalem();
                        k.kod = kod; k.ad = ad; k.birim = birim; k.barkod = barkodNo; k.siparisteYok = true;
                        kalemler.put(kod, k);
                        miktarSor(k, null);
                    }
                }).show();
    }

    private void duzelt(final Kalem k) {
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setText(k.gelen == Math.floor(k.gelen) ? String.valueOf((long) k.gelen) : String.valueOf(k.gelen).replace(".", ","));
        e.selectAll();
        new AlertDialog.Builder(this).setTitle(k.ad).setMessage("Gelen toplam miktar (" + k.birim + "). 0 yazılırsa satır gelmedi sayılır.")
                .setView(e).setNegativeButton("Vazgeç", null)
                .setPositiveButton("Kaydet", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try {
                            String t = e.getText().toString().trim();
                            double m = Double.parseDouble(t.contains(",") ? t.replace(".", "").replace(",", ".") : t);
                            if (m < 0 || m > 999999) throw new NumberFormatException();
                            k.gelen = m;
                            if (m == 0 && k.siparisteYok) kalemler.remove(k.kod);
                            listele();
                        } catch (NumberFormatException ex) { yaz(Ui.HATA, "Geçerli bir miktar yazın."); }
                    }
                }).show();
    }

    // ---- 3. Gönderim ----

    private void gonderSor() {
        int eksik = 0, fazla = 0, yeni = 0;
        for (Kalem k : kalemler.values()) {
            if (k.siparisteYok) { yeni++; continue; }
            if (k.gelen < k.siparis - 0.0005) eksik++;
            else if (k.gelen > k.siparis + 0.0005) fazla++;
        }
        String m = "Tedarikçi: " + cariAdi + "\n" + ozet.getText()
                + (eksik > 0 ? "\n• " + eksik + " kalem eksik geldi ya da hiç gelmedi (siparişte açık kalır)" : "")
                + (fazla > 0 ? "\n• " + fazla + " kalem siparişten fazla" : "")
                + (yeni > 0 ? "\n• " + yeni + " kalem siparişte yok" : "")
                + "\n\nMerkez onayına gönderilsin mi? Onaylanınca Mikro'ya yazılır.";
        new AlertDialog.Builder(this).setTitle("Merkeze gönder").setMessage(m).setNegativeButton("Vazgeç", null)
                .setPositiveButton("Gönder", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { gonder(); }
                }).show();
    }

    private void gonder() {
        try {
            JSONArray s = new JSONArray();
            for (Kalem k : kalemler.values()) {
                if (k.gelen <= 0) continue;
                JSONObject o = new JSONObject().put("urun", k.kod).put("miktar", k.gelen);
                if (k.fiyat > 0) o.put("birimFiyat", k.fiyat);
                s.put(o);
            }
            JSONArray sip = new JSONArray();
            for (String[] x : secilenSiparisler) sip.put(new JSONObject().put("seri", x[0]).put("sira", Integer.parseInt(x[1])));
            String tarih = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
            JSONObject o = new JSONObject().put("tur", "planli").put("cariKod", cariKod).put("depoNo", depo).put("tarih", tarih)
                    .put("belgeNo", belgeNo.getText().toString().trim()).put("belgeTarih", tarih).put("siparisler", sip).put("satirlar", s);
            final String ozetMetni = "Planlı alış irsaliyesi, " + cariAdi + ", " + s.length() + " satır";
            gonderiliyor = true;
            listele();
            yaz(Ui.SOLUK, "Gönderiliyor…");
            final String[] evrakId = new String[1];
            final List<java.io.File> fotolar = foto.dosyalar();
            evrakId[0] = Kuyruk.isle(this, TUR, "/api/alis-irsaliye-talep", o, ozetMetni, new Api.Sonuc() {
                @Override public void tamam(String govde) {
                    gonderiliyor = false;
                    fotograflar(evrakId[0], fotolar, ozetMetni);
                    bitir("✓ Gönderildi: " + Kuyruk.sonucMetni(TUR, govde) + ".");
                }
                @Override public void hata(int d, String m) {
                    gonderiliyor = false;
                    if (Kuyruk.tekrarDenenir(d)) {
                        fotograflar(evrakId[0], fotolar, ozetMetni);
                        bitir("Merkeze ulaşılamadı. İrsaliye cihazda kaydedildi; bağlantı gelince merkeze gönderilecek.");
                        return;
                    }
                    listele();
                    bip(false);
                    yaz(Ui.HATA, "Gönderilemedi: " + m);
                }
            });
        } catch (Exception e) { gonderiliyor = false; yaz(Ui.HATA, e.getMessage()); }
    }

    private void fotograflar(String evrakId, List<java.io.File> fotolar, String ad) {
        if (evrakId == null || fotolar.isEmpty()) return;
        Kuyruk.fotograflariGonder(this, evrakId, "alis_irsaliyesi", ad, fotolar);
        foto.birak();
    }

    private void bitir(String m) {
        bip(true);
        kalemler.clear();
        secilenSiparisler.clear();
        belgeNo.setText("");
        baslikEkrani();
        yaz(Ui.VURGU, m);
    }

    // ---- yardımcılar ----

    private void cik() {
        boolean dolu = false;
        for (Kalem k : kalemler.values()) if (k.gelen > 0) dolu = true;
        if (!malKabul || !dolu) { if (malKabul) baslikEkrani(); else finish(); return; }
        new AlertDialog.Builder(this).setTitle("Çıkılsın mı?").setMessage("Okutulan ürünler gönderilmedi ve silinecek.")
                .setNegativeButton("Vazgeç", null)
                .setPositiveButton("Sil ve çık", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { kalemler.clear(); baslikEkrani(); siparisleriYukle(); }
                }).show();
    }

    @Override public void onBackPressed() { cik(); }

    @Override public boolean onOptionsItemSelected(MenuItem i) {
        if (i.getItemId() == android.R.id.home) cik();
        return true;
    }

    @Override protected void onActivityResult(int istek, int sonuc, Intent veri) {
        if (!foto.sonuc(istek, sonuc)) super.onActivityResult(istek, sonuc, veri);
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
}
