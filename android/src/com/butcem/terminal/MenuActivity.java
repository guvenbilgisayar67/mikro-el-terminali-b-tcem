package com.butcem.terminal;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

/**
 * Ana menü: kutular. Alış ve Satış alt menü açar (AltMenuActivity); diğerleri doğrudan ekranı.
 * Kullanıcının yetkisi olmayan kutu görünmez. Oturum süresi dolmuşsa kayıtlı bilgilerle sessizce yeniden girilir.
 */
public class MenuActivity extends Activity implements Kuyruk.Dinleyici {
    private Api api;
    private TextView durum, baslik;
    private GridLayout izgara;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        api = new Api(this);
        LinearLayout kok = Ui.dikey(this);
        kok.setBackgroundColor(Color.rgb(241, 245, 249));
        // Üst şerit: mağaza · kullanıcı, bağlantı ışığı ve bekleyen işlem sayısı (dokununca bekleyen işlemler).
        LinearLayout ust = Ui.dikey(this);
        ust.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.rgb(6, 95, 70), Color.rgb(31, 111, 80)}));
        int up = Ui.dp(this, 16);
        ust.setPadding(up, Ui.dp(this, 12), up, Ui.dp(this, 12));
        baslik = Ui.yazi(this, "", 19, true);
        baslik.setTextColor(Color.WHITE);
        ust.addView(baslik);
        durum = Ui.yazi(this, "", 13, false);
        durum.setTextColor(Color.rgb(209, 250, 229));
        ust.addView(durum, Ui.genis(this, 3));
        ust.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Kuyruk.goster(MenuActivity.this); }
        });
        kok.addView(ust);
        izgara = new GridLayout(this);
        izgara.setColumnCount(2);
        int p = Ui.dp(this, 7);
        izgara.setPadding(p, p, p, p);
        ScrollView s = new ScrollView(this);
        s.addView(izgara);
        kok.addView(s, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(kok);
        if (Katalog.eski(this)) Katalog.indir(this, new Katalog.Bitti() {
            @Override public void sonuc(int d, String m) { if (d != -1) Toast.makeText(MenuActivity.this, m, Toast.LENGTH_SHORT).show(); }
        });
    }

    @Override protected void onResume() {
        super.onResume();
        if (api.token() == null) { girise(); return; }
        setTitle("Bütçem Terminal");
        kutulariKur();
        Kuyruk.baslat(this, this);
        durumGoster();
        // Yetkiler panelden değişmiş olabilir; oturum düştüyse kayıtlı bilgilerle yeniden gir.
        api.get("/api/ben", new Api.Sonuc() {
            @Override public void tamam(String govde) {
                try { api.oturumKaydet(new JSONObject(govde)); kutulariKur(); durumGoster(); gelenSevkOku(); } catch (Exception ignored) { }
            }
            @Override public void hata(int d, String m) { if (d == 401) yenidenGir(); }
        });
    }

    @Override protected void onPause() {
        super.onPause();
        Kuyruk.durdur(this);
    }

    @Override public void degisti(String bilgi) {
        durumGoster();
        kutulariKur();
        if (bilgi != null) Toast.makeText(this, bilgi, Toast.LENGTH_LONG).show();
    }

    private void durumGoster() {
        String depo = api.depoNo() > 0 ? depoAdi(api.depoNo()) : "Merkez";
        baslik.setText(depo + (api.adSoyad().length() > 0 ? " · " + api.adSoyad() : ""));
        int n = Yerel.al(this).bekleyenSayisi();
        String isik = Api.cevrimici ? "<font color='#4ADE80'>●</font> Merkeze bağlı" : "<font color='#FCA5A5'>●</font> Çevrimdışı";
        durum.setText(android.text.Html.fromHtml(isik + (n > 0 ? " &nbsp;·&nbsp; Bekleyen " + n + " işlem" : "")));
    }

    /** Depo adı: cihazda saklanan depo listesinden; bulunamazsa numarası. */
    private String depoAdi(int no) {
        try {
            org.json.JSONArray a = new org.json.JSONArray(getSharedPreferences("butcem", MODE_PRIVATE).getString("depolar", "[]"));
            for (int i = 0; i < a.length(); i++)
                if (a.getJSONObject(i).optInt("no") == no) return a.getJSONObject(i).optString("ad").trim();
        } catch (Exception ignored) { }
        return "Depo " + no;
    }

    /** Deponuza yolda olan (teslim alınmamış) sevk sayısı: Depolar arası sevk kutusunda rozet. */
    private int gelenSevk;

    private void gelenSevkOku() {
        if (!api.yetkili("sevk") || api.depoNo() <= 0) { gelenSevk = 0; return; }
        api.get("/api/sevk/talep/gelen-sayisi?depo=" + api.depoNo(), new Api.Sonuc() {
            @Override public void tamam(String govde) {
                try {
                    int n = new JSONObject(govde).optInt("sayi");
                    if (n != gelenSevk) { gelenSevk = n; kutulariKur(); }
                } catch (Exception ignored) { }
            }
            @Override public void hata(int d, String m) { }
        });
    }

    private void kutulariKur() {
        izgara.removeAllViews();
        int bekleyen = Yerel.al(this).bekleyenSayisi();
        if (api.yetkili("alis_fatura") || api.yetkili("alis_irsaliye")) kutu(R.drawable.ik_alis, 0xFF10B981, 0xFF047857, "Alış", null, new Runnable() {
            @Override public void run() { altMenu("alis"); }
        });
        if (api.yetkili("satis_fatura")) kutu(R.drawable.ik_satis, 0xFF3B82F6, 0xFF1D4ED8, "Satış", null, new Runnable() {
            @Override public void run() { altMenu("satis"); }
        });
        if (api.yetkili("siparis_talep") || api.yetkili("siparis_onay")) kutu(R.drawable.ik_siparis, 0xFF8B5CF6, 0xFF6D28D9, "Siparişler", null, new Runnable() {
            @Override public void run() { altMenu("siparis"); }
        });
        if (api.yetkili("sevk")) kutu(R.drawable.ik_sevk, 0xFFF59E0B, 0xFFC2410C, "Depolar arası sevk", gelenSevk > 0 ? String.valueOf(gelenSevk) : null, new Runnable() {
            @Override public void run() { altMenu("sevk"); }
        });
        if (api.yetkili("odeme_talep") || api.yetkili("odeme_onay")) kutu(R.drawable.ik_odeme, 0xFFEAB308, 0xFFA16207, "Ödeme", null, new Runnable() {
            @Override public void run() { altMenu("odeme"); }
        });
        kutu(R.drawable.ik_fiyat, 0xFF06B6D4, 0xFF0E7490, "Fiyat sorgu", null, new Runnable() {
            @Override public void run() { startActivity(new Intent(MenuActivity.this, AnaActivity.class).putExtra("mod", "fiyat")); }
        });
        if (api.yetkili("etiket")) kutu(R.drawable.ik_etiket, 0xFFF43F5E, 0xFFBE123C, "Etiket", null, new Runnable() {
            @Override public void run() { startActivity(new Intent(MenuActivity.this, AnaActivity.class).putExtra("mod", "etiket")); }
        });
        if (api.yetkili("sayim")) kutu(R.drawable.ik_sayim, 0xFF0EA5E9, 0xFF0369A1, "Sayım", null, new Runnable() {
            @Override public void run() { altMenu("sayim"); }
        });
        kutu(R.drawable.ik_bekleyen, 0xFF64748B, 0xFF334155, "Bekleyen işlemler", bekleyen > 0 ? String.valueOf(bekleyen) : null, new Runnable() {
            @Override public void run() { Kuyruk.goster(MenuActivity.this); }
        });
        kutu(R.drawable.ik_gonder, 0xFF22C55E, 0xFF15803D, "Gönder", null, new Runnable() {
            @Override public void run() {
                int n = Yerel.al(MenuActivity.this).bekleyenSayisi();
                if (n == 0) { Toast.makeText(MenuActivity.this, "Gönderilecek işlem yok.", Toast.LENGTH_SHORT).show(); return; }
                Toast.makeText(MenuActivity.this, n + " işlem gönderiliyor…", Toast.LENGTH_SHORT).show();
                Kuyruk.gonder();
            }
        });
        kutu(R.drawable.ik_ayar, 0xFF94A3B8, 0xFF475569, "Ayarlar", null, new Runnable() {
            @Override public void run() { AyarlarActivity.ac(MenuActivity.this); }
        });
    }

    private void kutu(int simge, int renk1, int renk2, String ad, String rozet, final Runnable tik) {
        android.widget.FrameLayout k = Ui.buyukKaro(this, simge, renk1, renk2, ad, rozet);
        k.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { tik.run(); }
        });
        int g = (getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 14)) / 2;
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        int m = Ui.dp(this, 5);
        lp.width = g - 2 * m;
        lp.height = Ui.dp(this, 118);
        lp.setMargins(m, m, m, m);
        izgara.addView(k, lp);
    }

    private void altMenu(String grup) {
        startActivity(new Intent(this, AltMenuActivity.class).putExtra("grup", grup));
    }

    private void yenidenGir() {
        if (api.kullaniciAdi().length() == 0) { girise(); return; }
        api.girisYap(api.kullaniciAdi(), api.sifre(), new Api.Sonuc() {
            @Override public void tamam(String govde) {
                try { api.oturumKaydet(new JSONObject(govde)); kutulariKur(); } catch (Exception e) { girise(); }
            }
            // 400: ağ / mağaza uygun değil (mesaj giriş ekranında görünür).
            @Override public void hata(int d, String m) {
                if (d == 401 || d == 400) { api.cikis(); girise(); if (d == 400) Toast.makeText(MenuActivity.this, m, Toast.LENGTH_LONG).show(); }
            }
        });
    }

    private void girise() {
        startActivity(new Intent(this, GirisActivity.class));
        finish();
    }

    @Override public boolean onCreateOptionsMenu(Menu m) {
        m.add(0, 1, 0, "Ürün listesini güncelle");
        m.add(0, 2, 0, "Çıkış");
        return true;
    }

    @Override public boolean onOptionsItemSelected(MenuItem i) {
        if (i.getItemId() == 1) Katalog.indir(this, new Katalog.Bitti() {
            @Override public void sonuc(int d, String m) { Toast.makeText(MenuActivity.this, m, Toast.LENGTH_LONG).show(); }
        });
        else if (i.getItemId() == 2) { api.cikis(); girise(); }
        return true;
    }
}
