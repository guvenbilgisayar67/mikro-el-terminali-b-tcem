package com.butcem.terminal;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Evrak ekranlarında (sevk, alış / satış faturası, irsaliye, sipariş) okutulan ürünün miktarını soran pencere.
 * Varsayılan 1; yazılıp Enter / Ekle ile eklenir. Pencere açıkken yeni barkod okutulursa önceki ürün yazılı
 * miktarla eklenir ve yeni ürün açılır. Okuyucu klavye modundaysa barkod bu alana yazılır: 8 haneden uzun
 * giriş miktar değil barkod sayılır (önceki ürün 1 eklenir, barkod ayrıca okutulmuş gibi işlenir).
 */
final class MiktarPenceresi {
    interface Sonuc {
        void ekle(double miktar);
        /** Kullanıcı vazgeçti. */
        void vazgec();
        /** Miktar alanına barkod okundu. */
        void barkod(String barkod);
    }

    private static AlertDialog acik;
    private static Runnable acikOnay;

    private MiktarPenceresi() { }

    /** Açık pencere varsa yazılı miktarla onaylar (yeni okutma geldiğinde). */
    static void acikIseOnayla() {
        if (acik != null && acik.isShowing() && acikOnay != null) {
            Runnable r = acikOnay;
            acikOnay = null;
            r.run();
            acik.dismiss();
        }
        acik = null;
    }

    static void sor(final Activity a, String ad, String birim, double listede, String ek, final Sonuc s) {
        acikIseOnayla();
        final EditText e = new EditText(a);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setImeOptions(EditorInfo.IME_ACTION_DONE);
        e.setTextSize(24);
        e.setText("1");
        e.selectAll();
        final boolean[] bitti = { false };
        final Runnable onay = new Runnable() {
            @Override public void run() {
                if (bitti[0]) return;
                bitti[0] = true;
                String t = e.getText().toString().trim();
                if (t.length() >= 8 && t.matches("\\d+")) { s.ekle(1); s.barkod(t); return; }
                try {
                    double m = t.length() == 0 ? 1 : Double.parseDouble(t.replace(",", "."));
                    if (m <= 0 || m > 999999) throw new NumberFormatException();
                    s.ekle(m);
                } catch (NumberFormatException ex) {
                    Toast.makeText(a, "Geçersiz miktar, 1 eklendi. Satıra dokunarak düzeltebilirsiniz.", Toast.LENGTH_LONG).show();
                    s.ekle(1);
                }
            }
        };
        String mesaj = "Miktar (" + birim + ")" + (listede > 0 ? " · listede " + Ui.miktar(listede) : "") + (ek == null ? "" : "\n" + ek);
        final AlertDialog d = new AlertDialog.Builder(a).setTitle(ad).setMessage(mesaj).setView(e)
                .setPositiveButton("Ekle", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface x, int w) { onay.run(); }
                })
                .setNegativeButton("Vazgeç", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface x, int w) { if (!bitti[0]) { bitti[0] = true; s.vazgec(); } }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override public void onCancel(DialogInterface x) { if (!bitti[0]) { bitti[0] = true; s.vazgec(); } }
                })
                .create();
        e.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int id, KeyEvent k) {
                boolean enter = k != null && k.getKeyCode() == KeyEvent.KEYCODE_ENTER;
                if (id == EditorInfo.IME_ACTION_DONE || enter) {
                    if (k == null || k.getAction() == KeyEvent.ACTION_DOWN) { onay.run(); d.dismiss(); }
                    return true;
                }
                return false;
            }
        });
        if (d.getWindow() != null) d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        acik = d;
        acikOnay = onay;
        d.show();
    }
}
