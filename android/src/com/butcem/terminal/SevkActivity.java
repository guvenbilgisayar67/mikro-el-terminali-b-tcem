package com.butcem.terminal;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Depolar arası sevk: kendi deponuzdan başka depoya gönderilecek ürünleri okutun, miktarları düzeltin, kaydedin.
 * Sevk "yola çıkar": Mikro'ya hemen yazılmaz. Karşı depo malı okutup teslim alınca sevk fişi Mikro'ya yazılır
 * (fark varsa merkez onayından sonra).
 * Bağlantı yokken ürünler cihazdaki listeden bulunur, fiş cihazda bekler ve bağlantı gelince Mikro'ya gönderilir.
 */
public class SevkActivity extends Activity implements Kuyruk.Dinleyici {
    private Api api;
    private FotoAlani foto;
    private Yerel yerel;
    private EditText barkod;
    private TextView durum, mesaj, ozet;
    private LinearLayout liste;
    private Spinner cikisSecim, girisSecim;
    private Button kaydetDugmesi;
    private final List<Integer> depoNolari = new ArrayList<Integer>();
    private final Map<String, Kalem> kalemler = new LinkedHashMap<String, Kalem>();
    private boolean kaydediliyor;

    private static final class Kalem {
        final String kod, ad, birim;
        double birimFiyat = -1;     // bilinmiyorsa -1: maliyet kayıtta merkezde hesaplanır
        double miktar;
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

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        api = new Api(this);
        yerel = Yerel.al(this);
        setTitle("Sevk gönder");

        LinearLayout l = Ui.dikey(this);
        int p = Ui.dp(this, 14);
        l.setPadding(p, p, p, p);

        durum = Ui.yazi(this, "", 12, false);
        durum.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Kuyruk.goster(SevkActivity.this); }
        });
        l.addView(durum, Ui.genis(this, 0));

        l.addView(Ui.yazi(this, "Çıkış deposu", 13, false));
        cikisSecim = new Spinner(this);
        l.addView(cikisSecim, Ui.genis(this, 2));
        l.addView(Ui.yazi(this, "Giriş deposu (gönderilecek yer)", 13, false), Ui.genis(this, 8));
        girisSecim = new Spinner(this);
        l.addView(girisSecim, Ui.genis(this, 2));

        LinearLayout satir = Ui.yatay(this);
        barkod = new EditText(this);
        barkod.setHint("Barkod okutun");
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

        mesaj = Ui.yazi(this, "", 14, false);
        l.addView(mesaj, Ui.genis(this, 4));

        l.addView(Ui.yazi(this, "Gönderilecekler (miktarı değiştirmek için dokunun)", 13, false), Ui.genis(this, 10));
        liste = Ui.dikey(this);
        l.addView(liste, Ui.genis(this, 4));
        ozet = Ui.yazi(this, "", 14, true);
        l.addView(ozet, Ui.genis(this, 8));

        kaydetDugmesi = Ui.dugme(this, "Sevki gönder (yola çıkar)", true);
        kaydetDugmesi.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onayla(); }
        });
        foto = new FotoAlani(this);
        l.addView(foto.gorunum(), Ui.genis(this, 10));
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
        barkod.requestFocus();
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

    /** Depo listesi bağlantı yokken de seçilebilsin diye son hali saklanır. */
    private void depolariYukle() {
        final android.content.SharedPreferences ayar = getSharedPreferences("butcem", MODE_PRIVATE);
        api.get("/api/depolar", new Api.Sonuc() {
            @Override public void tamam(String govde) {
                ayar.edit().putString("depolar", govde).apply();
                depolariGoster(govde);
            }
            @Override public void hata(int d, String m) {
                durumGoster();
                String eski = ayar.getString("depolar", null);
                if (d == 0 && eski != null) depolariGoster(eski); else hataGoster(m);
            }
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
            ArrayAdapter<String> ad1 = new ArrayAdapter<String>(SevkActivity.this, android.R.layout.simple_spinner_dropdown_item, adlar);
            ArrayAdapter<String> ad2 = new ArrayAdapter<String>(SevkActivity.this, android.R.layout.simple_spinner_dropdown_item, adlar);
            cikisSecim.setAdapter(ad1);
            girisSecim.setAdapter(ad2);
            // Mağaza kullanıcısı yalnız kendi deposundan gönderir.
            if (kendi >= 0) { cikisSecim.setSelection(kendi); cikisSecim.setEnabled(false); girisSecim.setSelection(kendi == 0 ? 1 : 0); }
        } catch (Exception e) {
            hataGoster("Depolar okunamadı: " + e.getMessage());
        }
    }

    /** Ürün önce cihazdaki listede aranır (bağlantı gerekmez); maliyet fiyatı bağlantı varsa merkezden alınır. */
    private void okut(final String kod) {
        if (kod.length() == 0) return;
        MiktarPenceresi.acikIseOnayla();
        SiparisUrunEkrani.acikIseOnayla();
        barkod.setText("");
        final Yerel.Urun y = yerel.urunBul(kod);
        // Bağlantı yoksa ürün cihazdaki listeden alınır, ekranda stok bilgisi olmaz.
        if (y != null && !Api.cevrimici) { ekle(y.kod, y.ad, y.birim, null); return; }
        bilgi("Aranıyor…");
        api.get("/api/sevk/urun?k=" + kodla(kod) + "&cikis=" + depoNo(cikisSecim) + "&giris=" + depoNo(girisSecim), new Api.Sonuc() {
            @Override public void tamam(String govde) {
                durumGoster();
                bilgi("");
                try {
                    JSONObject u = new JSONObject(govde);
                    Kalem x = ekle(u.optString("kod"), u.optString("ad"), u.optString("birim"), u);
                    x.birimFiyat = u.optDouble("birimFiyat", -1);
                    listeyiGoster();
                } catch (Exception e) {
                    hataGoster("Beklenmeyen cevap: " + e.getMessage());
                }
            }
            @Override public void hata(int d, String m) {
                durumGoster();
                if (d == 0 && y != null) { bilgi(""); ekle(y.kod, y.ad, y.birim, null); return; }
                hataGoster(kod + ": " + (d == 0 ? "merkeze ulaşılamıyor ve ürün cihazdaki listede yok" : m));
            }
        });
    }

    /** Ürünü listeye alır ve miktarını sorar; vazgeçilirse yeni eklenen satır çıkarılır. */
    private int depoNo(Spinner sp) {
        int i = sp.getSelectedItemPosition();
        return i >= 0 && i < depoNolari.size() ? depoNolari.get(i) : -1;
    }

    private static String depoAdi(Spinner sp) {
        Object o = sp.getSelectedItem();
        if (o == null) return "";
        String t = o.toString();
        int i = t.indexOf(" · ");
        return i >= 0 ? t.substring(i + 3) : t;
    }

    private Kalem ekle(String kod, String ad, String birim, JSONObject bilgi) {
        Kalem x = kalemler.get(kod);
        final boolean yeni = x == null;
        if (yeni) { x = new Kalem(kod, ad, birim); kalemler.put(kod, x); }
        final Kalem k = x;
        SevkUrunEkrani.goster(this, k.ad, k.kod, k.birim, k.miktar, bilgi, depoAdi(cikisSecim), depoNo(girisSecim), depoAdi(girisSecim),
                new MiktarPenceresi.Sonuc() {
            @Override public void ekle(double m) {
                k.miktar += m;
                bilgi("+" + Ui.miktar(m) + " " + k.birim + " · " + k.ad + " (toplam " + Ui.miktar(k.miktar) + ")");
                listeyiGoster();
            }
            @Override public void vazgec() {
                if (yeni && k.miktar == 0) kalemler.remove(k.kod);
                listeyiGoster();
            }
            @Override public void barkod(String b) { okut(b); }
        });
        listeyiGoster();
        return x;
    }

    private void fiyatAl(String kod, final Kalem x) {
        api.get("/api/sevk/urun?k=" + kodla(kod), new Api.Sonuc() {
            @Override public void tamam(String govde) {
                try { x.birimFiyat = new JSONObject(govde).optDouble("birimFiyat", -1); listeyiGoster(); } catch (Exception ignored) { }
            }
            @Override public void hata(int d, String m) { durumGoster(); }
        });
    }

    private void listeyiGoster() {
        liste.removeAllViews();
        double toplam = 0;
        boolean bilinmeyen = false;
        for (final Kalem k : kalemler.values()) {
            TextView t = Ui.yazi(this, Ui.miktar(k.miktar) + " " + k.birim + "  ·  " + k.ad, 15, false);
            int p = Ui.dp(this, 8);
            t.setPadding(0, p, 0, p);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { miktarSor(k); }
            });
            liste.addView(t);
            if (k.birimFiyat < 0) bilinmeyen = true; else toplam += k.miktar * k.birimFiyat;
        }
        if (kalemler.isEmpty()) liste.addView(Ui.yazi(this, "Liste boş.", 14, false));
        ozet.setText(kalemler.size() + " ürün · maliyet " + Ui.para(toplam) + " ₺" + (bilinmeyen ? " (bazı ürünlerin maliyeti kayıtta hesaplanır)" : ""));
        kaydetDugmesi.setEnabled(!kalemler.isEmpty() && !kaydediliyor);
    }

    private void miktarSor(final Kalem k) {
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setText(Ui.miktar(k.miktar).replace(".", "").replace(",", "."));
        e.selectAll();
        new AlertDialog.Builder(this).setTitle(k.ad).setMessage("Miktar (" + k.birim + ")").setView(e)
                .setPositiveButton("Tamam", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try {
                            double m = Double.parseDouble(e.getText().toString().replace(",", "."));
                            if (m <= 0) kalemler.remove(k.kod); else k.miktar = m;
                            listeyiGoster();
                        } catch (NumberFormatException ex) { hataGoster("Geçerli bir miktar girin."); }
                    }
                })
                .setNeutralButton("Listeden çıkar", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { kalemler.remove(k.kod); listeyiGoster(); }
                })
                .setNegativeButton("Vazgeç", null).show();
    }

    private void onayla() {
        if (depoNolari.isEmpty() || kalemler.isEmpty()) return;
        final int cikis = depoNolari.get(cikisSecim.getSelectedItemPosition());
        final int giris = depoNolari.get(girisSecim.getSelectedItemPosition());
        if (cikis == giris) { hataGoster("Çıkış ve giriş deposu aynı olamaz."); return; }
        new AlertDialog.Builder(this).setTitle("Sevki gönder")
                .setMessage(kalemler.size() + " ürün " + cikisSecim.getSelectedItem() + " deposundan " + girisSecim.getSelectedItem() + " deposuna gönderilecek. Karşı depo teslim alınca Mikro'ya yazılır. Gönderilsin mi?")
                .setPositiveButton("Gönder", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { kaydet(cikis, giris); }
                })
                .setNegativeButton("Vazgeç", null).show();
    }

    private void kaydet(int cikis, int giris) {
        try {
            JSONArray satirlar = new JSONArray();
            for (Kalem k : kalemler.values()) satirlar.put(new JSONObject().put("urun", k.kod).put("miktar", k.miktar));
            // Tarih cihazdan: çevrimdışı kaydedilen fiş ertesi gün gönderilse de kaydedildiği güne yazılır.
            String tarih = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());
            JSONObject o = new JSONObject().put("cikisDepo", cikis).put("girisDepo", giris).put("tarih", tarih).put("satirlar", satirlar);
            final String ozetMetni = "Sevk " + cikis + " → " + giris + ", " + kalemler.size() + " ürün";
            kaydediliyor = true;
            listeyiGoster();
            bilgi("Kaydediliyor…");
            final String[] evrakId = new String[1];
            final java.util.List<java.io.File> fotolar = foto.dosyalar();
            evrakId[0] = Kuyruk.isle(this, "sevk", "/api/sevk", o, ozetMetni, new Api.Sonuc() {
                @Override public void tamam(String govde) {
                    kaydediliyor = false;
                    try {
                        JSONObject r = new JSONObject(govde);
                        kalemler.clear();
                        listeyiGoster();
                        fotograflariGonder(evrakId[0], fotolar, ozetMetni);
                        bilgi(r.optBoolean("yolda")
                                ? "Sevk " + r.optInt("sira") + " yola çıktı (" + r.optInt("satirSayisi") + " ürün). Karşı depo teslim alınca Mikro'ya yazılır."
                                : "Kaydedildi: sevk fişi " + r.optString("seri") + " " + r.optInt("sira") + ", " + r.optInt("satirSayisi") + " satır.");
                    } catch (Exception e) { hataGoster(e.getMessage()); }
                }
                @Override public void hata(int d, String m) {
                    kaydediliyor = false;
                    if (Kuyruk.tekrarDenenir(d)) {
                        fotograflariGonder(evrakId[0], fotolar, ozetMetni);
                        kalemler.clear();
                        listeyiGoster();
                        bilgi("Merkeze ulaşılamadı. Sevk cihazda kaydedildi; bağlantı gelince merkeze gönderilecek. "
                                + "Durumu üstteki satıra dokunarak görebilirsiniz.");
                        return;
                    }
                    listeyiGoster();
                    hataGoster("Kaydedilemedi: " + m);
                }
            });
        } catch (Exception e) {
            hataGoster(e.getMessage());
        }
    }

    @Override protected void onActivityResult(int istek, int durum, Intent veri) {
        if (!foto.sonuc(istek, durum)) super.onActivityResult(istek, durum, veri);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (isFinishing()) foto.sil();
    }

    /** Evrak merkeze ulaştı ya da cihazda sıraya girdi: fotoğrafları da sıraya koy (evraktan sonra gider). */
    private void fotograflariGonder(String evrakId, java.util.List<java.io.File> fotolar, String ad) {
        if (evrakId == null || fotolar.isEmpty()) return;
        Kuyruk.fotograflariGonder(this, evrakId, "sevk", ad, fotolar);
        foto.birak();
    }

    private void hataGoster(String m) { mesaj.setTextColor(Ui.HATA); mesaj.setText(m); }

    private void bilgi(String m) { mesaj.setTextColor(Ui.VURGU); mesaj.setText(m); }

    private static String kodla(String s) {
        try { return URLEncoder.encode(s, "UTF-8").replace("+", "%20"); } catch (Exception e) { return s; }
    }
}
