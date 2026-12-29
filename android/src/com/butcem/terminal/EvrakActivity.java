package com.butcem.terminal;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.MenuItem;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Evrak girişi: üstte başlık (cari, depo, belge no), altta okutulan ürün satırları (kod, ad, birim, miktar, fiyat).
 * Alış faturası ve toptan alış irsaliyesinde fiyat son alış fiyatıdır (KDV hariç); satış faturasında satış
 * listesindeki fiyattır (KDV dahil). Satıra dokunarak miktar ve fiyat değiştirilir.
 * Kayıt bağlantı yokken cihazda bekler, gelince Mikro'ya gönderilir (merkez aynı evrakı iki kez yazmaz).
 */
public class EvrakActivity extends Activity implements Kuyruk.Dinleyici {
    static final String ALIS_FATURASI = "alis_faturasi";
    static final String ALIS_IRSALIYESI = "alis_irsaliyesi";
    static final String ALIS_IADE = "alis_iade";
    static final String SATIS_FATURASI = "satis_faturasi";
    static final String SATIS_IRSALIYESI = "satis_irsaliyesi";

    private Api api;
    private FotoAlani foto;
    private Yerel yerel;
    private String tur;
    private boolean alis;
    private TextView durum, cariYazi, mesaj, ozet;
    private EditText belgeNo, barkod;
    private Spinner depoSecim;
    private LinearLayout liste;
    private Button kaydetDugmesi;
    private String cariKod, cariAdi;
    private final List<Integer> depoNolari = new ArrayList<Integer>();
    /** Satırlar. "Aynı ürünü birleştir" açıkken aynı ürün tek satırda toplanır; kapalıyken her okutma yeni satırdır. */
    private final List<Kalem> kalemler = new ArrayList<Kalem>();
    private boolean birlestir = true;
    private boolean kaydediliyor;

    private static final class Kalem {
        final String kod, ad, birim;
        double miktar;
        double fiyat = -1;   // bilinmiyorsa -1: kaydetmeden önce yazılmalı
        Kalem(String kod, String ad, String birim) { this.kod = kod; this.ad = ad; this.birim = birim; }
    }

    private final BroadcastReceiver tarayici = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String v = i.getStringExtra("value");
            if (v == null) v = i.getStringExtra("scannerdata");
            if (v == null) v = i.getStringExtra("barcode_string");
            if (v != null && v.trim().length() > 0) okut(v.trim());
        }
    };

    /** Merkez onayına giden evrak (Mikro'ya onaydan sonra yazılır). */
    private boolean onayli() { return ALIS_IRSALIYESI.equals(tur) || ALIS_IADE.equals(tur); }

    static String ad(String tur) {
        if (ALIS_FATURASI.equals(tur)) return "Alış faturası";
        if (ALIS_IRSALIYESI.equals(tur)) return "Plansız toptan alış irsaliyesi";
        if (ALIS_IADE.equals(tur)) return "Toptan alış iade irsaliyesi";
        if (SATIS_FATURASI.equals(tur)) return "Satış faturası";
        if (SATIS_IRSALIYESI.equals(tur)) return "Toptan satış irsaliyesi";
        return "Evrak";
    }

    private String yol() {
        if (ALIS_FATURASI.equals(tur)) return "/api/fatura/alis";
        // Toptan alış irsaliyesi Mikro'ya doğrudan yazılmaz: merkez onayına düşer (AlisIrsaliyeTalepleri).
        if (onayli()) return "/api/alis-irsaliye-talep";
        if (SATIS_IRSALIYESI.equals(tur)) return "/api/fatura/satis-irsaliye";
        return "/api/fatura/satis";
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        api = new Api(this);
        yerel = Yerel.al(this);
        tur = getIntent().getStringExtra("tur");
        if (tur == null) tur = SATIS_FATURASI;
        alis = !SATIS_FATURASI.equals(tur) && !SATIS_IRSALIYESI.equals(tur);
        setTitle(ad(tur));
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);

        LinearLayout l = Ui.dikey(this);
        int p = Ui.dp(this, 14);
        l.setPadding(p, p, p, p);

        durum = Ui.yazi(this, "", 12, false);
        durum.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Kuyruk.goster(EvrakActivity.this); }
        });
        l.addView(durum, Ui.genis(this, 0));

        // --- Başlık ---
        LinearLayout baslik = Ui.dikey(this);
        baslik.setBackground(Ui.kart(this));
        int ip = Ui.dp(this, 10);
        baslik.setPadding(ip, ip, ip, ip);
        baslik.addView(Ui.yazi(this, alis ? "Tedarikçi (cari)" : "Müşteri (cari)", 13, false));
        cariYazi = Ui.yazi(this, "Seçmek için dokunun", 16, true);
        cariYazi.setTextColor(Ui.VURGU);
        cariYazi.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        cariYazi.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { cariSec(); }
        });
        baslik.addView(cariYazi);
        baslik.addView(Ui.yazi(this, "Depo", 13, false), Ui.genis(this, 4));
        depoSecim = new Spinner(this);
        baslik.addView(depoSecim);
        if (alis) {
            baslik.addView(Ui.yazi(this, ALIS_FATURASI.equals(tur) ? "Fatura no (zorunlu)" : "İrsaliye no", 13, false), Ui.genis(this, 4));
            belgeNo = new EditText(this);
            belgeNo.setSingleLine(true);
            belgeNo.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            belgeNo.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
                @Override public void onTextChanged(CharSequence s, int a, int c, int d) { }
                @Override public void afterTextChanged(Editable s) { dugmeyiAyarla(); }
            });
            baslik.addView(belgeNo);
        }
        l.addView(baslik, Ui.genis(this, 6));

        // --- Satır girişi ---
        // Fotoğraf üstte: irsaliye / fatura kâğıdı ürün okutmadan önce çekilebilsin, merkezde evrakla birlikte görünür.
        foto = new FotoAlani(this);
        l.addView(foto.gorunum(), Ui.genis(this, 8));

        LinearLayout satir = Ui.yatay(this);
        barkod = new EditText(this);
        barkod.setHint("Barkod okutun / stok kodu");
        barkod.setSingleLine(true);
        barkod.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        barkod.setImeOptions(EditorInfo.IME_ACTION_DONE);
        barkod.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int id, KeyEvent e) {
                boolean enter = e != null && e.getKeyCode() == KeyEvent.KEYCODE_ENTER;
                if (id == EditorInfo.IME_ACTION_DONE || id == EditorInfo.IME_ACTION_SEARCH || enter) {
                    if (e == null || e.getAction() == KeyEvent.ACTION_DOWN) okut(barkod.getText().toString().trim());
                    return true;
                }
                return false;
            }
        });
        satir.addView(barkod, Ui.agirlik(this, 1, 0));
        Button ekle = Ui.dugme(this, "Ekle", false);
        ekle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { okut(barkod.getText().toString().trim()); }
        });
        satir.addView(ekle, Ui.agirlik(this, 0, 8));
        l.addView(satir, Ui.genis(this, 10));

        final SharedPreferences ayarlar = getSharedPreferences("butcem", MODE_PRIVATE);
        birlestir = ayarlar.getBoolean("evrakBirlestir", true);
        CheckBox birKutu = new CheckBox(this);
        birKutu.setText("Aynı ürünü tek satırda birleştir");
        birKutu.setChecked(birlestir);
        birKutu.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean x) {
                birlestir = x;
                ayarlar.edit().putBoolean("evrakBirlestir", x).apply();
                bilgi(x ? "Aynı ürün okutulunca mevcut satıra eklenir." : "Her okutma ayrı satır olur (satıra dokunup birleştirebilirsiniz).");
            }
        });
        l.addView(birKutu, Ui.genis(this, 4));

        mesaj = Ui.yazi(this, "", 14, false);
        l.addView(mesaj, Ui.genis(this, 4));

        l.addView(Ui.yazi(this, "Satırlar (miktar / fiyat değiştirmek için dokunun) · fiyat "
                + (alis ? "KDV hariç" : "KDV dahil"), 13, false), Ui.genis(this, 10));
        liste = Ui.dikey(this);
        l.addView(liste, Ui.genis(this, 4));
        // Dip toplam: satır sayısı, toplam miktar (birim birim) ve tutar, belirgin kutuda.
        LinearLayout dip = Ui.dikey(this);
        android.graphics.drawable.GradientDrawable dz = Ui.kart(this);
        dz.setColor(0xFFEAF5EF);
        dz.setStroke(Ui.dp(this, 2), Ui.VURGU);
        dip.setBackground(dz);
        int dp10 = Ui.dp(this, 10);
        dip.setPadding(dp10, dp10, dp10, dp10);
        ozet = Ui.yazi(this, "", 16, true);
        ozet.setTextColor(0xFF1F2933);
        dip.addView(ozet);
        l.addView(dip, Ui.genis(this, 8));

        kaydetDugmesi = Ui.dugme(this, onayli() ? "Merkeze onaya gönder" : ad(tur) + " kaydet", true);
        kaydetDugmesi.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onayla(); }
        });
        l.addView(kaydetDugmesi, Ui.genis(this, 10));

        ScrollView sv = new ScrollView(this);
        sv.addView(l);
        setContentView(sv);
        depolariYukle();
        listeyiGoster();
    }

    @Override protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter();
        f.addAction("android.intent.action.SCANRESULT");
        f.addAction("com.android.server.scannerservice.broadcast");
        registerReceiver(tarayici, f);
        Kuyruk.baslat(this, this);
        durumGoster();
    }

    @Override protected void onPause() {
        super.onPause();
        unregisterReceiver(tarayici);
        Kuyruk.durdur(this);
    }

    @Override public void degisti(String bilgi) {
        durumGoster();
        if (bilgi != null) Toast.makeText(this, bilgi, Toast.LENGTH_LONG).show();
    }

    private void durumGoster() {
        durum.setText(Kuyruk.durumMetni(this));
        durum.setTextColor(Api.cevrimici ? Ui.SOLUK : Ui.HATA);
    }

    // --- Cari ---

    private void cariSec() {
        CariSecici.ac(this, alis ? "Tedarikçi seç" : "Müşteri seç", new CariSecici.Secildi() {
            @Override public void sec(String kod, String unvan) {
                cariKod = kod;
                cariAdi = unvan;
                cariYazi.setText(unvan + "\n" + kod);
                cariYazi.setTextColor(0xFF1F2933);
                dugmeyiAyarla();
            }
        });
    }

    // --- Depo ---

    private void depolariYukle() {
        final SharedPreferences ayar = getSharedPreferences("butcem", MODE_PRIVATE);
        String eski = ayar.getString("depolar", null);
        if (eski != null) depolariGoster(eski);
        api.get("/api/depolar", new Api.Sonuc() {
            @Override public void tamam(String govde) {
                ayar.edit().putString("depolar", govde).apply();
                depolariGoster(govde);
            }
            @Override public void hata(int d, String m) { durumGoster(); }
        });
    }

    private void depolariGoster(String govde) {
        try {
            JSONArray a = new JSONArray(govde);
            List<String> adlar = new ArrayList<String>();
            depoNolari.clear();
            int kendi = -1;
            for (int i = 0; i < a.length(); i++) {
                JSONObject d = a.getJSONObject(i);
                depoNolari.add(d.optInt("no"));
                adlar.add(d.optInt("no") + " · " + d.optString("ad").trim());
                if (d.optInt("no") == api.depoNo()) kendi = i;
            }
            depoSecim.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, adlar));
            // Mağaza kullanıcısı yalnız kendi deposuna evrak keser.
            if (kendi >= 0) { depoSecim.setSelection(kendi); depoSecim.setEnabled(false); }
        } catch (Exception e) {
            hataGoster("Depolar okunamadı: " + e.getMessage());
        }
    }

    // --- Satırlar ---

    private void okut(final String kod) {
        if (kod.length() == 0) return;
        MiktarPenceresi.acikIseOnayla();
        barkod.setText("");
        Yerel.Urun y = yerel.urunBul(kod);
        if (y != null) {
            Kalem x = ekle(y.kod, y.ad, y.birim);
            if (x.fiyat < 0) {
                if (!alis && y.fiyat > 0) { x.fiyat = y.fiyat; listeyiGoster(); }
                else fiyatAl(y.kod, x);
            }
            return;
        }
        bilgi("Aranıyor…");
        api.get("/api/fatura/urun?k=" + kodla(kod), new Api.Sonuc() {
            @Override public void tamam(String govde) {
                durumGoster();
                try {
                    JSONObject u = new JSONObject(govde);
                    Kalem x = ekle(u.optString("kod"), u.optString("ad"), u.optString("birim"));
                    if (x.fiyat < 0) {
                        if (alis) { x.fiyat = u.optDouble("sonAlis", 0); listeyiGoster(); }
                        else fiyatAl(x.kod, x);
                    }
                } catch (Exception e) { hataGoster("Beklenmeyen cevap: " + e.getMessage()); }
            }
            @Override public void hata(int d, String m) {
                durumGoster();
                hataGoster(kod + ": " + (d == 0 ? "merkeze ulaşılamıyor ve ürün cihazdaki listede yok" : m));
            }
        });
    }

    /** Ürünü listeye alır ve miktarını sorar; vazgeçilirse yeni eklenen satır çıkarılır. */
    private Kalem ekle(String kod, String ad, String birim) {
        Kalem x = null;
        if (birlestir) for (Kalem k : kalemler) if (k.kod.equals(kod)) { x = k; break; }
        Kalem ayni = null;
        for (Kalem k : kalemler) if (k.kod.equals(kod)) ayni = k;
        final boolean yeni = x == null;
        if (yeni) {
            x = new Kalem(kod, ad, birim);
            if (ayni != null) x.fiyat = ayni.fiyat;   // ayrı satırda da aynı fiyatla başlar
            kalemler.add(x);
        }
        final Kalem k = x;
        MiktarPenceresi.sor(this, k.ad, k.birim, k.miktar, null, new MiktarPenceresi.Sonuc() {
            @Override public void ekle(double m) {
                k.miktar += m;
                bilgi("+" + Ui.miktar(m) + " " + k.birim + " · " + k.ad + " (toplam " + Ui.miktar(k.miktar) + ")");
                listeyiGoster();
            }
            @Override public void vazgec() {
                if (yeni && k.miktar == 0) kalemler.remove(k);
                listeyiGoster();
            }
            @Override public void barkod(String b) { okut(b); }
        });
        listeyiGoster();
        return x;
    }

    /** Alışta son alış fiyatı, satışta satış listesi fiyatı. Bağlantı yoksa fiyat satıra dokunularak yazılır. */
    private void fiyatAl(String kod, final Kalem x) {
        String yol = alis ? "/api/fatura/urun?k=" + kodla(kod) : "/api/stok/" + kodla(kod) + "?miktar=false";
        api.get(yol, new Api.Sonuc() {
            @Override public void tamam(String govde) {
                try {
                    JSONObject o = new JSONObject(govde);
                    x.fiyat = alis ? o.optDouble("sonAlis", 0) : o.getJSONObject("urun").optDouble("fiyat", 0);
                    listeyiGoster();
                } catch (Exception ignored) { }
            }
            @Override public void hata(int d, String m) { durumGoster(); }
        });
    }

    private void listeyiGoster() {
        liste.removeAllViews();
        double toplam = 0;
        boolean eksik = false;
        int no = 0;
        Map<String, Double> birimler = new LinkedHashMap<String, Double>();
        Map<String, Integer> adet = new LinkedHashMap<String, Integer>();
        for (Kalem k : kalemler) { Integer n = adet.get(k.kod); adet.put(k.kod, n == null ? 1 : n + 1); }
        for (final Kalem k : kalemler) {
            no++;
            LinearLayout s = Ui.dikey(this);
            s.setBackground(Ui.kart(this));
            int p = Ui.dp(this, 10);
            s.setPadding(p, p, p, p);
            boolean ayrik = adet.get(k.kod) > 1;
            s.addView(Ui.yazi(this, no + ". " + k.ad + (ayrik ? "  (ayrı satır)" : ""), 15, true));
            String fiyat = k.fiyat < 0 ? "fiyat yok, dokunup yazın" : Ui.para(k.fiyat) + " ₺  =  " + Ui.para(k.miktar * k.fiyat) + " ₺";
            TextView alt = Ui.yazi(this, k.kod + "  ·  " + Ui.miktar(k.miktar) + " " + k.birim + "  ×  " + fiyat, 13, false);
            alt.setTextColor(k.fiyat < 0 ? Ui.HATA : Ui.SOLUK);
            s.addView(alt);
            s.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { satirDuzenle(k); }
            });
            liste.addView(s, Ui.genis(this, 6));
            if (k.fiyat < 0) eksik = true; else toplam += k.miktar * k.fiyat;
            String b = k.birim == null || k.birim.trim().length() == 0 ? "adet" : k.birim.trim();
            Double eski = birimler.get(b);
            birimler.put(b, (eski == null ? 0 : eski) + k.miktar);
        }
        if (kalemler.isEmpty()) liste.addView(Ui.yazi(this, "Henüz ürün okutulmadı.", 14, false));
        StringBuilder m = new StringBuilder();
        for (Map.Entry<String, Double> e : birimler.entrySet()) {
            if (m.length() > 0) m.append(" + ");
            m.append(Ui.miktar(e.getValue())).append(" ").append(e.getKey());
        }
        ozet.setText("Toplam satır: " + kalemler.size() + "  ·  ürün: " + adet.size()
                + "\nToplam miktar: " + (m.length() == 0 ? "0" : m.toString())
                + "\nTutar: " + Ui.para(toplam) + " ₺ (" + (alis ? "KDV hariç" : "KDV dahil") + ")"
                + (eksik ? "\nFiyatı eksik satır var" : ""));
        dugmeyiAyarla();
    }

    private boolean fiyatEksik() {
        for (Kalem k : kalemler) if (k.fiyat < 0) return true;
        return false;
    }

    private void dugmeyiAyarla() {
        boolean belge = !ALIS_FATURASI.equals(tur) || (belgeNo != null && belgeNo.getText().toString().trim().length() > 0);
        kaydetDugmesi.setEnabled(!kaydediliyor && !kalemler.isEmpty() && cariKod != null && belge && !fiyatEksik());
    }

    private void satirDuzenle(final Kalem k) {
        LinearLayout f = Ui.dikey(this);
        int p = Ui.dp(this, 20);
        f.setPadding(p, p / 2, p, 0);
        f.addView(Ui.yazi(this, "Miktar (" + k.birim + ")", 13, false));
        final EditText m = sayiAlani(k.miktar);
        f.addView(m);
        f.addView(Ui.yazi(this, "Birim fiyat (" + (alis ? "KDV hariç" : "KDV dahil") + ")", 13, false), Ui.genis(this, 8));
        final EditText fy = sayiAlani(k.fiyat < 0 ? -1 : k.fiyat);
        f.addView(fy);
        int ayni = 0;
        for (Kalem x : kalemler) if (x.kod.equals(k.kod)) ayni++;
        final AlertDialog[] pencere = new AlertDialog[1];
        LinearLayout dugmeler = Ui.yatay(this);
        Button ayir = Ui.dugme(this, "Satırı ayır", false);
        ayir.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pencere[0].dismiss(); satirAyir(k); }
        });
        dugmeler.addView(ayir, Ui.agirlik(this, 1, 0));
        if (ayni > 1) {
            Button bir = Ui.dugme(this, "Birleştir (" + ayni + " satır)", false);
            bir.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { pencere[0].dismiss(); satirBirlestir(k); }
            });
            dugmeler.addView(bir, Ui.agirlik(this, 1, 8));
        }
        f.addView(dugmeler, Ui.genis(this, 12));
        pencere[0] = new AlertDialog.Builder(this).setTitle(k.ad).setView(f)
                .setPositiveButton("Tamam", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try {
                            double yeniMiktar = Double.parseDouble(m.getText().toString().replace(",", "."));
                            String fs = fy.getText().toString().replace(",", ".").trim();
                            if (fs.length() > 0) {
                                double yeniFiyat = Double.parseDouble(fs);
                                if (yeniFiyat < 0) throw new NumberFormatException();
                                k.fiyat = yeniFiyat;
                            }
                            if (yeniMiktar <= 0) kalemler.remove(k); else k.miktar = yeniMiktar;
                            listeyiGoster();
                        } catch (NumberFormatException ex) { hataGoster("Geçerli bir sayı girin."); }
                    }
                })
                .setNeutralButton("Satırı sil", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { kalemler.remove(k); listeyiGoster(); }
                })
                .setNegativeButton("Vazgeç", null).show();
    }

    /** Satırdan bir miktarı ayrı satıra alır (ör. farklı fiyat ya da ayrı kalem olarak görünmesi için). */
    private void satirAyir(final Kalem k) {
        LinearLayout f = Ui.dikey(this);
        int p = Ui.dp(this, 20);
        f.setPadding(p, p / 2, p, 0);
        f.addView(Ui.yazi(this, "Mevcut: " + Ui.miktar(k.miktar) + " " + k.birim + ". Yeni satıra alınacak miktar:", 13, false));
        final EditText m = sayiAlani(k.miktar > 1 ? Math.floor(k.miktar / 2) : -1);
        f.addView(m);
        new AlertDialog.Builder(this).setTitle("Satırı ayır · " + k.ad).setView(f)
                .setPositiveButton("Ayır", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try {
                            double a = Double.parseDouble(m.getText().toString().replace(",", "."));
                            if (a <= 0 || a >= k.miktar) { hataGoster("Ayrılacak miktar 0'dan büyük, " + Ui.miktar(k.miktar) + "'den küçük olmalı."); return; }
                            Kalem y = new Kalem(k.kod, k.ad, k.birim);
                            y.miktar = a;
                            y.fiyat = k.fiyat;
                            k.miktar -= a;
                            kalemler.add(kalemler.indexOf(k) + 1, y);
                            bilgi(k.ad + ": " + Ui.miktar(k.miktar) + " + " + Ui.miktar(a) + " olarak iki satıra ayrıldı.");
                            listeyiGoster();
                        } catch (NumberFormatException ex) { hataGoster("Geçerli bir sayı girin."); }
                    }
                })
                .setNegativeButton("Vazgeç", null).show();
    }

    /** Aynı ürünün bütün satırlarını bu satırda toplar (fiyat bu satırınki kalır). */
    private void satirBirlestir(Kalem k) {
        double top = 0;
        int n = 0;
        for (java.util.Iterator<Kalem> it = kalemler.iterator(); it.hasNext(); ) {
            Kalem x = it.next();
            if (!x.kod.equals(k.kod)) continue;
            top += x.miktar;
            n++;
            if (x != k) it.remove();
        }
        k.miktar = top;
        bilgi(k.ad + ": " + n + " satır birleştirildi, toplam " + Ui.miktar(top) + " " + k.birim + ".");
        listeyiGoster();
    }

    private EditText sayiAlani(double deger) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        if (deger >= 0) e.setText(String.valueOf(Math.round(deger * 10000) / 10000.0).replaceAll("\\.0$", ""));
        e.selectAll();
        return e;
    }

    // --- Kayıt ---

    private void onayla() {
        if (depoNolari.isEmpty()) { hataGoster("Depo listesi yok: bir kez bağlantı varken bu ekranı açın."); return; }
        new AlertDialog.Builder(this).setTitle(ad(tur))
                .setMessage(cariAdi + "\n" + depoSecim.getSelectedItem() + "\n" + ozet.getText() + (onayli() ? "\n\nMerkez onayına gönderilsin mi? Onaylanınca Mikro'ya yazılır." : "\n\nMikro'ya kaydedilsin mi?"))
                .setPositiveButton("Kaydet", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { kaydet(); }
                })
                .setNegativeButton("Vazgeç", null).show();
    }

    private void kaydet() {
        try {
            JSONArray satirlar = new JSONArray();
            for (Kalem k : kalemler)
                satirlar.put(new JSONObject().put("urun", k.kod).put("miktar", k.miktar).put("birimFiyat", k.fiyat).put("kdvDahil", !alis));
            // Tarih cihazdan: çevrimdışı kaydedilen evrak sonra gönderilse de kaydedildiği güne yazılır.
            String tarih = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
            int depo = depoNolari.get(depoSecim.getSelectedItemPosition());
            JSONObject o = new JSONObject().put("cariKod", cariKod).put("depoNo", depo).put("tarih", tarih).put("satirlar", satirlar);
            if (ALIS_IRSALIYESI.equals(tur)) o.put("tur", "plansiz");
            if (ALIS_IADE.equals(tur)) o.put("tur", "iade");
            if (belgeNo != null && belgeNo.getText().toString().trim().length() > 0) {
                o.put("belgeNo", belgeNo.getText().toString().trim());
                o.put("belgeTarih", tarih);
            }
            final String ozetMetni = ad(tur) + ", " + cariAdi + ", " + kalemler.size() + " satır";
            kaydediliyor = true;
            dugmeyiAyarla();
            bilgi("Kaydediliyor…");
            final String[] evrakId = new String[1];
            final java.util.List<java.io.File> fotolar = foto.dosyalar();
            evrakId[0] = Kuyruk.isle(this, tur, yol(), o, ozetMetni, new Api.Sonuc() {
                @Override public void tamam(String govde) {
                    kaydediliyor = false;
                    fotograflariGonder(evrakId[0], fotolar, ozetMetni);
                    temizle();
                    bilgi("Kaydedildi: " + Kuyruk.sonucMetni(tur, govde) + ".");
                    if (ALIS_IADE.equals(tur)) {
                        try { IadeYazdir.sor(EvrakActivity.this, api, new org.json.JSONObject(govde).getInt("id")); } catch (Exception ignored) { }
                    }
                }
                @Override public void hata(int d, String m) {
                    kaydediliyor = false;
                    if (Kuyruk.tekrarDenenir(d)) {
                        fotograflariGonder(evrakId[0], fotolar, ozetMetni);
                        temizle();
                        bilgi("Merkeze ulaşılamadı. Evrak cihazda kaydedildi; bağlantı gelince ya da Gönder'e basınca Mikro'ya gönderilecek.");
                        return;
                    }
                    dugmeyiAyarla();
                    hataGoster("Kaydedilemedi: " + m);
                }
            });
        } catch (Exception e) {
            kaydediliyor = false;
            hataGoster(e.getMessage());
        }
    }

    private void temizle() {
        kalemler.clear();
        if (belgeNo != null) belgeNo.setText("");
        listeyiGoster();
    }

    private void cik() {
        if (kalemler.isEmpty()) { finish(); return; }
        new AlertDialog.Builder(this).setTitle("Çıkılsın mı?")
                .setMessage("Kaydedilmemiş " + kalemler.size() + " satır silinecek.")
                .setPositiveButton("Çık", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { finish(); }
                })
                .setNegativeButton("Vazgeç", null).show();
    }

    @Override public void onBackPressed() { cik(); }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (isFinishing()) foto.sil();
    }

    @Override protected void onActivityResult(int istek, int durum, Intent veri) {
        if (!foto.sonuc(istek, durum)) super.onActivityResult(istek, durum, veri);
    }

    /** Evrak merkeze ulaştı ya da cihazda sıraya girdi: fotoğrafları da sıraya koy (evraktan sonra gider). */
    private void fotograflariGonder(String evrakId, java.util.List<java.io.File> fotolar, String ad) {
        if (evrakId == null || fotolar.isEmpty()) return;
        Kuyruk.fotograflariGonder(this, evrakId, onayli() ? ALIS_IRSALIYESI : tur, ad, fotolar);
        foto.birak();
    }

    @Override public boolean onOptionsItemSelected(MenuItem i) {
        if (i.getItemId() == android.R.id.home) cik();
        return true;
    }

    private void hataGoster(String m) { mesaj.setTextColor(Ui.HATA); mesaj.setText(m); }

    private void bilgi(String m) { mesaj.setTextColor(Ui.VURGU); mesaj.setText(m); }

    static String kodla(String s) {
        try { return URLEncoder.encode(s, "UTF-8").replace("+", "%20"); } catch (Exception e) { return s; }
    }
}
