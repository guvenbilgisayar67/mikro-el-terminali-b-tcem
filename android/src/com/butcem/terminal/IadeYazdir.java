package com.butcem.terminal;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.widget.Toast;

import org.json.JSONObject;

/**
 * Alış iade irsaliyesini mağazadaki A4 yazıcıya gönderir (mağaza bilgisayarındaki Bütçem yazdırma programı basar).
 * Yazıcı merkezde Yönetim › Yazıcılar'da mağazaya "a4" olarak tanımlı olmalı. Bağlantı gerekir.
 */
final class IadeYazdir {
    private IadeYazdir() { }

    static void sor(final Activity a, final Api api, final int talepId) {
        new AlertDialog.Builder(a).setTitle("İade irsaliyesi " + talepId)
                .setMessage("Mağazadaki yazıcıdan yazdırılsın mı?")
                .setPositiveButton("🖨 Yazdır", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { yazdir(a, api, talepId); }
                })
                .setNegativeButton("Sonra", null).show();
    }

    static void yazdir(final Activity a, Api api, int talepId) {
        Toast.makeText(a, "Yazıcıya gönderiliyor…", Toast.LENGTH_SHORT).show();
        api.post("/api/alis-irsaliye-talep/" + talepId + "/yazdir", new JSONObject(), new Api.Sonuc() {
            @Override public void tamam(String govde) {
                String yazici = "";
                try { yazici = new JSONObject(govde).optString("yazici"); } catch (Exception ignored) { }
                Toast.makeText(a, "Yazıcıya gönderildi" + (yazici.length() > 0 ? " (" + yazici + ")" : "") + ".", Toast.LENGTH_LONG).show();
            }
            @Override public void hata(int d, String m) {
                new AlertDialog.Builder(a).setTitle("Yazdırılamadı")
                        .setMessage(d == 0 ? "Merkeze ulaşılamıyor. Bağlantı gelince \"Onaydaki irsaliyelerim\" ekranından yazdırabilirsiniz." : m)
                        .setPositiveButton("Tamam", null).show();
            }
        });
    }
}
