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

/** Verilen ödemeler: son 60 günün ödeme talepleri ve durumları. Bağlantı gerekir. Bakiye gösterilmez. */
public class OdemeListeActivity extends Activity {
    private Api api;
    private LinearLayout liste;
    private TextView mesaj;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        api = new Api(this);
        setTitle("Verilen ödemeler");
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
        api.get("/api/odeme-talep", new Api.Sonuc() {
            @Override public void tamam(String govde) {
                try {
                    JSONArray a = new JSONArray(govde);
                    liste.removeAllViews();
                    yaz(Ui.SOLUK, a.length() == 0 ? "Son 60 günde ödeme yok." : "Son 60 gün");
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
        TextView ust = Ui.yazi(this, o.optString("cariAd") + "\n" + (onay ? "✓ Onaylandı" + (o.isNull("mikroSira") ? "" : " · Mikro " + o.optInt("mikroSira"))
                : red ? "✕ Reddedildi" : "⏳ Onay bekliyor"), 15, true);
        ust.setTextColor(onay ? Ui.VURGU : red ? Ui.HATA : Color.rgb(180, 120, 0));
        s.addView(ust);
        String z = o.optString("zaman");
        if (z.length() >= 16) z = z.substring(8, 10) + "." + z.substring(5, 7) + " " + z.substring(11, 16);
        double tutar = o.isNull("onayTutar") ? o.optDouble("tutar") : o.optDouble("onayTutar");
        StringBuilder alt = new StringBuilder(z).append(" · ").append(Ui.para(tutar)).append(" ₺ · ")
                .append("havale".equals(o.optString("sekil")) ? "Havale" : "Nakit").append(" · ").append(o.optString("olusturan"));
        if (onay && !o.isNull("onayTutar") && o.optDouble("onayTutar") != o.optDouble("tutar"))
            alt.append("\nBildirilen ").append(Ui.para(o.optDouble("tutar"))).append(" ₺, patron ").append(Ui.para(o.optDouble("onayTutar"))).append(" ₺ onayladı");
        if (o.optString("aciklama").length() > 0) alt.append("\n").append(o.optString("aciklama"));
        if (!o.isNull("redSebebi") && o.optString("redSebebi").length() > 0) alt.append("\nSebep: ").append(o.optString("redSebebi"));
        TextView t = Ui.yazi(this, alt.toString(), 13, false);
        t.setTextColor(Ui.SOLUK);
        s.addView(t);
        liste.addView(s, Ui.genis(this, 8));
    }

    private void yaz(int renk, String m) { mesaj.setTextColor(renk); mesaj.setText(m); }

    @Override public boolean onOptionsItemSelected(MenuItem i) {
        if (i.getItemId() == android.R.id.home) finish();
        return true;
    }
}
