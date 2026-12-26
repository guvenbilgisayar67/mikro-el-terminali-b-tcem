package com.butcem.terminal;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.MenuItem;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** Merkeze gönderilen toptan alış irsaliyeleri (planlı / plansız): son 60 gün, onay durumu ve Mikro numarası. Bağlantı gerekir. */
public class IrsaliyeTalepListeActivity extends Activity {
    private Api api;
    private LinearLayout liste;
    private TextView mesaj;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        api = new Api(this);
        setTitle("Onaydaki irsaliyelerim");
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        LinearLayout l = Ui.dikey(this);
        int p = Ui.dp(this, 14);
        l.setPadding(p, p, p, p);
        mesaj = Ui.yazi(this, "Yükleniyor…", 14, false);
        l.addView(mesaj);
        liste = Ui.dikey(this);
        l.addView(liste, Ui.genis(this, 4));
        ScrollView s = new ScrollView(this);
        s.addView(l);
        setContentView(s);
    }

    @Override protected void onResume() {
        super.onResume();
        api.get("/api/alis-irsaliye-talep?durum=", new Api.Sonuc() {
            @Override public void tamam(String govde) {
                try {
                    JSONArray a = new JSONArray(govde);
                    liste.removeAllViews();
                    yaz(Ui.SOLUK, a.length() == 0 ? "Son 60 günde gönderilen irsaliye yok." : "Son 60 gün");
                    for (int i = 0; i < a.length(); i++) satir(a.getJSONObject(i));
                } catch (Exception e) { yaz(Ui.HATA, e.getMessage()); }
            }
            @Override public void hata(int d, String m) { yaz(Ui.HATA, d == 0 ? "Merkeze ulaşılamıyor: bu liste bağlantı gerektirir." : m); }
        });
    }

    private void satir(JSONObject o) {
        LinearLayout s = Ui.dikey(this);
        s.setBackground(Ui.kart(this));
        int p = Ui.dp(this, 10);
        s.setPadding(p, p, p, p);
        String d = o.optString("durum");
        boolean onay = "onaylandi".equals(d), red = "reddedildi".equals(d);
        TextView ust = Ui.yazi(this, o.optString("cariAd") + "\n" + (onay ? "✓ Mikro'ya işlendi · " + o.optString("mikroSeri") + " " + o.optInt("mikroSira")
                : red ? "✕ Reddedildi" : "⏳ Merkez onayı bekliyor"), 15, true);
        ust.setTextColor(onay ? Ui.VURGU : red ? Ui.HATA : Color.rgb(180, 120, 0));
        s.addView(ust);
        String z = o.optString("zaman");
        if (z.length() >= 16) z = z.substring(8, 10) + "." + z.substring(5, 7) + " " + z.substring(11, 16);
        StringBuilder alt = new StringBuilder("No ").append(o.optInt("id")).append(" · ").append(z).append(" · ")
                .append("planli".equals(o.optString("tur")) ? "Planlı (" + o.optString("siparisler").replace("|", " ").replace(";", ", ") + ")" : "iade".equals(o.optString("tur")) ? "İADE" : "satis".equals(o.optString("tur")) ? "TOPTAN SATIŞ" : "Plansız")
                .append("\nİrsaliye no ").append(o.optString("belgeNo")).append(" · ").append(o.optInt("satirSayisi")).append(" kalem · ")
                .append(Ui.para(o.optDouble("tutar"))).append(" ₺ · ").append(o.optString("olusturan"));
        if (!o.isNull("redSebebi") && o.optString("redSebebi").length() > 0) alt.append("\nSebep: ").append(o.optString("redSebebi"));
        TextView t = Ui.yazi(this, alt.toString(), 13, false);
        t.setTextColor(Ui.SOLUK);
        s.addView(t);
        if ("iade".equals(o.optString("tur")) && !red) {
            final int id = o.optInt("id");
            android.widget.Button y = Ui.dugme(this, "🖨 Yazdır (mağaza yazıcısı)", false);
            y.setOnClickListener(new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View v) { IadeYazdir.yazdir(IrsaliyeTalepListeActivity.this, api, id); }
            });
            s.addView(y, Ui.genis(this, 6));
        }
        liste.addView(s, Ui.genis(this, 8));
    }

    private void yaz(int renk, String m) { mesaj.setTextColor(renk); mesaj.setText(m); }

    @Override public boolean onOptionsItemSelected(MenuItem i) {
        if (i.getItemId() == android.R.id.home) finish();
        return true;
    }
}
