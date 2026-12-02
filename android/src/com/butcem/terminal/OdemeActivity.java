package com.butcem.terminal;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.InputType;
import android.view.MenuItem;
import android.view.View;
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

import java.util.ArrayList;
import java.util.List;

/**
 * Cariye ödeme: cari, ödeme şekli (nakit / havale), tutar, açıklama, isteğe bağlı makbuz fotoğrafı.
 * Mikro'ya hemen yazılmaz; merkezde patron onaylayınca kasa ödeme fişi (nakit) ya da tediye makbuzu (havale) olur.
 * Cari bakiyesi terminalde gösterilmez. Bağlantı yoksa ödeme cihazda bekler.
 */
public class OdemeActivity extends Activity implements Kuyruk.Dinleyici {
    private Api api;
    private TextView durum, mesaj, cariYazi;
    private EditText tutar, aciklama;
    private Spinner depoSecim, sekilSecim;
    private Button gonderDugmesi;
    private FotoAlani foto;
    private final List<Integer> depoNolari = new ArrayList<Integer>();
    private String cariKod, cariAd;
    private boolean gonderiliyor;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        api = new Api(this);
        setTitle("Ödeme");
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);

        LinearLayout l = Ui.dikey(this);
        int p = Ui.dp(this, 14);
        l.setPadding(p, p, p, p);
        durum = Ui.yazi(this, "", 12, false);
        durum.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Kuyruk.goster(OdemeActivity.this); }
        });
        l.addView(durum);

        l.addView(etiket("Ödemeyi yapan mağaza"), Ui.genis(this, 8));
        depoSecim = new Spinner(this);
        l.addView(depoSecim);

        l.addView(etiket("Cari (dokunup ünvanla arayın)"), Ui.genis(this, 10));
        cariYazi = Ui.yazi(this, "Cari seçmek için dokunun", 17, true);
        cariYazi.setTextColor(Ui.VURGU);
        cariYazi.setBackground(Ui.kart(this));
        int ip = Ui.dp(this, 12);
        cariYazi.setPadding(ip, ip, ip, ip);
        cariYazi.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { cariSec(); }
        });
        l.addView(cariYazi, Ui.genis(this, 4));

        l.addView(etiket("Ödeme şekli"), Ui.genis(this, 10));
        sekilSecim = new Spinner(this);
        sekilSecim.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, new String[]{"Nakit (kasadan)", "Havale"}));
        l.addView(sekilSecim);

        l.addView(etiket("Tutar (₺)"), Ui.genis(this, 10));
        tutar = new EditText(this);
        tutar.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        tutar.setTextSize(26);
        tutar.setHint("0,00");
        l.addView(tutar);

        l.addView(etiket("Açıklama"), Ui.genis(this, 10));
        aciklama = new EditText(this);
        aciklama.setSingleLine(true);
        aciklama.setHint("ör. Kasım çay faturası");
        l.addView(aciklama);

        foto = new FotoAlani(this);
        l.addView(foto.gorunum(), Ui.genis(this, 12));

        mesaj = Ui.yazi(this, "", 14, false);
        l.addView(mesaj, Ui.genis(this, 8));
        gonderDugmesi = Ui.dugme(this, "Onaya gönder", true);
        gonderDugmesi.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onayla(); }
        });
        l.addView(gonderDugmesi, Ui.genis(this, 10));
        TextView not = Ui.yazi(this, "Ödeme patron onayından sonra Mikro'ya yazılır. Durumunu Ödeme → Verilen ödemeler'den izleyin.", 12, false);
        not.setTextColor(Ui.SOLUK);
        l.addView(not, Ui.genis(this, 8));

        ScrollView sv = new ScrollView(this);
        sv.addView(l);
        setContentView(sv);
        depolariYukle();
    }

    private TextView etiket(String s) {
        TextView t = Ui.yazi(this, s, 13, false);
        t.setTextColor(Ui.SOLUK);
        return t;
    }

    @Override protected void onResume() {
        super.onResume();
        Kuyruk.baslat(this, this);
        durumGoster();
    }

    @Override protected void onPause() {
        super.onPause();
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

    private void depolariYukle() {
        final SharedPreferences ayar = getSharedPreferences("butcem", MODE_PRIVATE);
        String eski = ayar.getString("depolar", null);
        if (eski != null) depolariGoster(eski);
        api.get("/api/depolar", new Api.Sonuc() {
            @Override public void tamam(String govde) {
                ayar.edit().putString("depolar", govde).apply();
                if (depoNolari.isEmpty()) depolariGoster(govde);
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
            if (kendi >= 0) { depoSecim.setSelection(kendi); depoSecim.setEnabled(false); }
        } catch (Exception e) { hataGoster("Depolar okunamadı: " + e.getMessage()); }
    }

    private void cariSec() {
        CariSecici.ac(this, "Cari seç", new CariSecici.Secildi() {
            @Override public void sec(String kod, String unvan) {
                cariKod = kod;
                cariAd = unvan;
                cariYazi.setText(unvan + "\n" + kod);
                cariYazi.setTextColor(0xFF1F2933);
            }
        });
    }

    private double tutarOku() {
        // "15.000,50" (Türkçe) ya da "15000.50" (cihaz klavyesi): virgül varsa noktalar binlik ayracıdır.
        String t = tutar.getText().toString().trim();
        t = t.contains(",") ? t.replace(".", "").replace(",", ".") : t;
        try { return Double.parseDouble(t); } catch (NumberFormatException e) { return 0; }
    }

    private void onayla() {
        final double t = tutarOku();
        if (depoNolari.isEmpty()) { hataGoster("Depo listesi yüklenmedi; bağlantıyı kontrol edin."); return; }
        if (cariKod == null) { hataGoster("Cari seçin."); return; }
        if (t <= 0) { hataGoster("Geçerli bir tutar yazın."); return; }
        final boolean nakit = sekilSecim.getSelectedItemPosition() == 0;
        new AlertDialog.Builder(this).setTitle("Onaya gönder")
                .setMessage(cariAd + "\n" + Ui.para(t) + " ₺ · " + (nakit ? "nakit" : "havale") + "\n\nPatron onayından sonra Mikro'ya yazılacak. Gönderilsin mi?")
                .setPositiveButton("Gönder", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { gonder(t, nakit); }
                })
                .setNegativeButton("Vazgeç", null).show();
    }

    private void gonder(double t, boolean nakit) {
        try {
            JSONObject o = new JSONObject().put("depo", depoNolari.get(depoSecim.getSelectedItemPosition())).put("cariKod", cariKod)
                    .put("sekil", nakit ? "nakit" : "havale").put("tutar", t).put("aciklama", aciklama.getText().toString().trim());
            final String ozetMetni = "Ödeme, " + cariAd + ", " + Ui.para(t) + " ₺";
            final String[] id = new String[1];
            final List<java.io.File> fotolar = foto.dosyalar();
            gonderiliyor = true;
            gonderDugmesi.setEnabled(false);
            bilgi("Gönderiliyor…");
            id[0] = Kuyruk.isle(this, "odeme_talep", "/api/odeme-talep", o, ozetMetni, new Api.Sonuc() {
                @Override public void tamam(String govde) {
                    gonderiliyor = false;
                    fotograflar(id[0], fotolar, ozetMetni);
                    temizle();
                    bilgi("Ödeme patron onayına gönderildi (" + Kuyruk.sonucMetni("odeme_talep", govde) + ").");
                }
                @Override public void hata(int d, String m) {
                    gonderiliyor = false;
                    if (Kuyruk.tekrarDenenir(d)) {
                        fotograflar(id[0], fotolar, ozetMetni);
                        temizle();
                        bilgi("Merkeze ulaşılamadı. Ödeme cihazda kaydedildi; bağlantı gelince onaya gider.");
                        return;
                    }
                    gonderDugmesi.setEnabled(true);
                    hataGoster("Gönderilemedi: " + m);
                }
            });
        } catch (Exception e) {
            gonderiliyor = false;
            gonderDugmesi.setEnabled(true);
            hataGoster(e.getMessage());
        }
    }

    private void fotograflar(String id, List<java.io.File> fotolar, String ad) {
        if (id == null || fotolar.isEmpty()) return;
        Kuyruk.fotograflariGonder(this, id, "odeme", ad, fotolar);
        foto.birak();
    }

    private void temizle() {
        cariKod = null;
        cariAd = null;
        cariYazi.setText("Cari seçmek için dokunun");
        cariYazi.setTextColor(Ui.VURGU);
        tutar.setText("");
        aciklama.setText("");
        gonderDugmesi.setEnabled(true);
    }

    private boolean doluMu() {
        return cariKod != null || tutar.getText().length() > 0 || !foto.dosyalar().isEmpty();
    }

    private void cik() {
        if (!doluMu() || gonderiliyor) { finish(); return; }
        new AlertDialog.Builder(this).setTitle("Çıkılsın mı?").setMessage("Gönderilmemiş ödeme silinecek.")
                .setPositiveButton("Çık", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { finish(); }
                })
                .setNegativeButton("Vazgeç", null).show();
    }

    @Override public void onBackPressed() { cik(); }

    @Override public boolean onOptionsItemSelected(MenuItem i) {
        if (i.getItemId() == android.R.id.home) cik();
        return true;
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (isFinishing()) foto.sil();
    }

    @Override protected void onActivityResult(int istek, int durum, Intent veri) {
        if (!foto.sonuc(istek, durum)) super.onActivityResult(istek, durum, veri);
    }

    private void hataGoster(String m) { mesaj.setTextColor(Ui.HATA); mesaj.setText(m); }

    private void bilgi(String m) { mesaj.setTextColor(Ui.VURGU); mesaj.setText(m); }
}
