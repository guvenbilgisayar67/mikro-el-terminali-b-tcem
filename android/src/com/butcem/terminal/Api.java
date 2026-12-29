package com.butcem.terminal;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Sunucu ile konuşan küçük yardımcı. İstekler arka planda çalışır, sonuç ana iş parçacığına döner. */
public final class Api {
    public interface Sonuc {
        void tamam(String govde);
        void hata(int durum, String mesaj);
    }

    private static final ExecutorService ARKA = Executors.newFixedThreadPool(6);
    private static final Handler ANA = new Handler(Looper.getMainLooper());

    private final SharedPreferences ayar;

    /** Son isteğin sonucuna göre: sunucuya ulaşılamadıysa false. Ekranlar çevrimiçi / çevrimdışı göstergesi için kullanır. */
    public static volatile boolean cevrimici = true;

    public Api(Context c) {
        ayar = c.getSharedPreferences("butcem", Context.MODE_PRIVATE);
    }

    public String sunucu() { return ayar.getString("sunucu", "http://192.168.1.10:5080"); }
    public String token() { return ayar.getString("token", null); }
    /** Cihaz kimliği: ilk açılışta üretilir, merkez bu kimliği onaylar (uygulama silinirse yenisi üretilir). */
    public String cihazId() {
        String id = ayar.getString("cihazId", null);
        if (id == null) {
            id = java.util.UUID.randomUUID().toString();
            ayar.edit().putString("cihazId", id).apply();
        }
        return id;
    }

    public String adSoyad() { return ayar.getString("adSoyad", ""); }
    public int depoNo() { return ayar.getInt("depoNo", 0); }
    public int sonYazici() { return ayar.getInt("yazici", 0); }

    /** Ayarlar'da kaydedilen giriş bilgileri (personel yalnız "Giriş"e basar). */
    public String kullaniciAdi() { return ayar.getString("kullaniciAdi", ""); }
    public String sifre() { return ayar.getString("sifre", ""); }
    public String ayarSifresi() { return ayar.getString("ayarSifresi", ""); }

    public void girisBilgileriKaydet(String kullaniciAdi, String sifre, String ayarSifresi) {
        ayar.edit().putString("kullaniciAdi", kullaniciAdi).putString("sifre", sifre).putString("ayarSifresi", ayarSifresi).apply();
    }

    public void girisYap(String kullaniciAdi, String sifre, Sonuc s) {
        try {
            JSONObject g = new JSONObject();
            g.put("kullaniciAdi", kullaniciAdi);
            g.put("sifre", sifre);
            istek("POST", "/api/giris", g.toString(), null, s);
        } catch (Exception e) {
            s.hata(0, e.getMessage());
        }
    }

    public void sunucuKaydet(String s) {
        ayar.edit().putString("sunucu", s.trim().replaceAll("/+$", "")).apply();
    }

    public void oturumKaydet(JSONObject o) {
        SharedPreferences.Editor e = ayar.edit();
        if (o.has("token")) e.putString("token", o.optString("token"));
        StringBuilder y = new StringBuilder(",");
        JSONArray a = o.optJSONArray("yetkiler");
        if (a != null) for (int i = 0; i < a.length(); i++) y.append(a.optString(i)).append(',');
        e.putString("adSoyad", o.optString("adSoyad"))
                .putString("rol", o.optString("rol"))
                .putString("yetkiler", y.toString())
                .putInt("depoNo", o.isNull("depoNo") ? 0 : o.optInt("depoNo"))
                .apply();
    }

    /** Yönetici her şeye yetkilidir; diğerleri panelin Yönetim ekranında işaretlenen yetkilere. */
    public boolean yetkili(String yetki) {
        return "admin".equals(ayar.getString("rol", "")) || ayar.getString("yetkiler", "").contains("," + yetki + ",");
    }

    public void yaziciKaydet(int id) { ayar.edit().putInt("yazici", id).apply(); }

    public void cikis() { ayar.edit().remove("token").apply(); }

    public void get(String yol, Sonuc s) { istek("GET", yol, null, null, s); }

    public void post(String yol, JSONObject govde, Sonuc s) { istek("POST", yol, govde.toString(), null, s); }

    /** Gövdesi hazır JSON metni olan istek (örn. dizi). */
    public void postMetin(String yol, String govde, Sonuc s) { istek("POST", yol, govde, null, s); }

    /** Bekleyen işlem gönderimi: sunucu aynı kimlikle gelen isteği ikinci kez işlemez. */
    public void postIslem(String yol, String govde, String istemciId, Sonuc s) { istek("POST", yol, govde, istemciId, s); }

    private void istek(final String yontem, final String yol, final String govde, final String istemciId, final Sonuc s) {
        final String adres = sunucu() + yol;
        final String tk = token();
        final String cihaz = cihazId();
        final String model = (android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL).trim();
        ARKA.execute(new Runnable() {
            @Override public void run() {
                int durum = 0;
                String metin;
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(adres).openConnection();
                    c.setConnectTimeout(8000);
                    c.setReadTimeout(30000);
                    c.setRequestMethod(yontem);
                    c.setRequestProperty("Accept", "application/json");
                    // Sunucu el terminali oturumunu mağaza ağına (IP aralığına) göre denetler.
                    c.setRequestProperty("X-Cihaz", "terminal");
                    c.setRequestProperty("X-Cihaz-Id", cihaz);
                    c.setRequestProperty("X-Cihaz-Model", model.replaceAll("[^\\x20-\\x7E]", "?"));
                    if (tk != null) c.setRequestProperty("Authorization", "Bearer " + tk);
                    if (istemciId != null) c.setRequestProperty("X-Istemci-Id", istemciId);
                    if (govde != null) {
                        c.setDoOutput(true);
                        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                        OutputStream os = c.getOutputStream();
                        os.write(govde.getBytes("UTF-8"));
                        os.close();
                    }
                    durum = c.getResponseCode();
                    InputStream is = durum >= 400 ? c.getErrorStream() : c.getInputStream();
                    metin = is == null ? "" : oku(is);
                    c.disconnect();
                } catch (Exception e) {
                    metin = "Sunucuya ulaşılamadı (" + e.getClass().getSimpleName() + "). VPN bağlantısını ve sunucu adresini kontrol edin.";
                }
                cevrimici = durum > 0;
                final int d = durum;
                final String m = metin;
                ANA.post(new Runnable() {
                    @Override public void run() {
                        if (d >= 200 && d < 300) s.tamam(m);
                        else s.hata(d, hataMesaji(d, m));
                    }
                });
            }
        });
    }

    private static String hataMesaji(int durum, String govde) {
        if (durum == 401) return "Oturum süresi doldu ya da bilgiler hatalı.";
        if (durum == 403) return "Bu işlem için yetkiniz yok.";
        if (durum == 404) return "Bulunamadı.";
        if (govde == null || govde.length() == 0) return "Hata " + durum;
        try {
            Object j = new org.json.JSONTokener(govde).nextValue();
            if (j instanceof String) return (String) j;
            if (j instanceof JSONObject) {
                JSONObject o = (JSONObject) j;
                if (o.has("hata")) return o.optString("hata");
                if (o.has("title")) return o.optString("title");
            }
        } catch (Exception ignored) { }
        return govde.length() > 200 ? govde.substring(0, 200) : govde;
    }

    private static String oku(InputStream is) throws java.io.IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] tampon = new byte[8192];
        int n;
        while ((n = is.read(tampon)) > 0) b.write(tampon, 0, n);
        is.close();
        return b.toString("UTF-8");
    }
}
