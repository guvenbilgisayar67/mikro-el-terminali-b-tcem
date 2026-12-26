package com.butcem.terminal;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

/**
 * Alış ve Satış kutularının alt menüsü. Yeni evrak türü eklemek için ALTLAR'a bir satır eklemek yeterli:
 * { grup, ad, simge, evrak türü (EvrakActivity'deki tür) }. Tür boşsa kutu "hazırlanıyor" der.
 */
public class AltMenuActivity extends Activity {
    private static final String[][] ALTLAR = {
            { "alis", "Planlı toptan alış irsaliyesi", "📋", "alis_planli", "alis_irsaliye" },
            { "alis", "Plansız toptan alış irsaliyesi", "📦", EvrakActivity.ALIS_IRSALIYESI, "alis_irsaliye" },
            { "alis", "Toptan alış iade irsaliyesi", "↩️", EvrakActivity.ALIS_IADE, "alis_irsaliye" },
            { "alis", "Onaydaki irsaliyelerim", "⏳", "alis_irs_liste", "alis_irsaliye" },
            { "satis", "Satış faturası", "🧾", EvrakActivity.SATIS_FATURASI },
            { "satis", "Toptan satış irsaliyesi", "📦", EvrakActivity.SATIS_IRSALIYESI },
            { "satis", "Onaydaki irsaliyelerim", "⏳", "alis_irs_liste" },
            { "siparis", "Planlı sipariş", "📊", "siparis_planli" },
            { "siparis", "Plansız sipariş", "✍️", "siparis_plansiz" },
            { "siparis", "Verilen siparişler", "📑", "siparis_liste" },
            { "odeme", "Ödeme yap", "💳", "odeme_yeni" },
            { "odeme", "Verilen ödemeler", "📑", "odeme_liste" },
            { "sayim", "Kontrolsüz sayım", "🔢", "sayim_kontrolsuz" },
            { "sayim", "Kontrollü sayım", "✅", "sayim_kontrollu" },
            { "sevk", "Sevk gönder", "🚚", "sevk_yeni" },
            { "sevk", "Gelen sevkler (teslim al)", "📥", "sevk_gelen" },
            { "sevk", "Gönderdiğim sevkler", "📤", "sevk_giden" },
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        final String grup = getIntent().getStringExtra("grup");
        final Api yetki = new Api(this);
        boolean alis = "alis".equals(grup), siparis = "siparis".equals(grup), odeme = "odeme".equals(grup), sayim = "sayim".equals(grup),
                sevk = "sevk".equals(grup);
        setTitle(alis ? "Alış" : siparis ? "Siparişler" : odeme ? "Ödeme" : sayim ? "Sayım" : sevk ? "Depolar arası sevk" : "Satış");
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        int renk = alis ? Color.rgb(230, 244, 238) : siparis ? Color.rgb(237, 233, 254) : odeme ? Color.rgb(254, 243, 199) : sayim ? Color.rgb(224, 242, 254)
                : sevk ? Color.rgb(255, 237, 213) : Color.rgb(232, 240, 254);

        LinearLayout l = Ui.dikey(this);
        int p = Ui.dp(this, 14);
        l.setPadding(p, p, p, p);
        GridLayout izgara = new GridLayout(this);
        izgara.setColumnCount(2);
        int g = (getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 28)) / 2;
        int m = Ui.dp(this, 5);
        for (final String[] a : ALTLAR) {
            if (!a[0].equals(grup)) continue;
            // 5. sütun: kutuyu görmek için gereken yetki (alış faturası ile alış irsaliyesi ayrı yetkidir).
            if (a.length > 4 && !yetki.yetkili(a[4])) continue;
            LinearLayout k = Ui.karo(this, a[2], renk, a[1], a[3].length() == 0 ? "yakında" : null);
            k.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { ac(a); }
            });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = g - 2 * m;
            lp.height = Ui.dp(this, 130);
            lp.setMargins(m, m, m, m);
            izgara.addView(k, lp);
        }
        l.addView(izgara);
        ScrollView s = new ScrollView(this);
        s.addView(l);
        setContentView(s);
    }

    private void ac(String[] a) {
        if (a[3].length() == 0) {
            Toast.makeText(this, a[1] + " hazırlanıyor: Mikro'daki örnek evrakla doğrulandıktan sonra açılacak.", Toast.LENGTH_LONG).show();
            return;
        }
        if ("alis_planli".equals(a[3])) { startActivity(new Intent(this, PlanliIrsaliyeActivity.class)); return; }
        if ("alis_irs_liste".equals(a[3])) { startActivity(new Intent(this, IrsaliyeTalepListeActivity.class)); return; }
        if ("bekleyen".equals(a[3])) { startActivity(new Intent(this, BekleyenIrsaliyeActivity.class)); return; }
        if ("sevk_yeni".equals(a[3])) { startActivity(new Intent(this, SevkActivity.class)); return; }
        if ("sevk_gelen".equals(a[3]) || "sevk_giden".equals(a[3])) {
            startActivity(new Intent(this, SevkTeslimActivity.class).putExtra("mod", a[3].substring(5)));
            return;
        }
        if ("sayim_kontrolsuz".equals(a[3])) { startActivity(new Intent(this, SayimActivity.class)); return; }
        if ("sayim_kontrollu".equals(a[3])) { startActivity(new Intent(this, KontrolluSayimActivity.class)); return; }
        if ("odeme_yeni".equals(a[3])) { startActivity(new Intent(this, OdemeActivity.class)); return; }
        if ("odeme_liste".equals(a[3])) { startActivity(new Intent(this, OdemeListeActivity.class)); return; }
        if ("siparis_liste".equals(a[3])) { startActivity(new Intent(this, SiparisListeActivity.class)); return; }
        if (a[3].startsWith("siparis_")) {
            startActivity(new Intent(this, SiparisActivity.class).putExtra("tur", a[3].substring(8)));
            return;
        }
        startActivity(new Intent(this, EvrakActivity.class).putExtra("tur", a[3]));
    }

    @Override public boolean onOptionsItemSelected(MenuItem i) {
        if (i.getItemId() == android.R.id.home) finish();
        return true;
    }
}
