using System.Security.Claims;
using Butcem.Api.Infrastructure;
using Dapper;

namespace Butcem.Api.Features;

/// <summary>
/// Cari ödeme listesi: ayın günlerine planlanan tedarikçi ödemeleri (ButcemApp.CariOdemeleri). Mikro'dan seçilen caride tutar
/// önerisi bir önceki ayın son günündeki bakiyedir. "Öde" denince Mikro'ya mevcut evraklarla yazılır:
///   havale → tediye makbuzu (KasaIslemleri.Tediye, banka), nakit → kasa ödeme fişi (KasaIslemleri.Fis),
///   çek    → firma çeki çıkış bordrosu (CekIslemleri.Cikis, banka hesabından yeni çek).
/// Kredi kartı ve serbest yazılan (Mikro'da olmayan) satırlar yalnız "ödendi" işaretlenir, Mikro'ya yazılmaz.
/// </summary>
public static class CariOdemeleri
{
    public const string Nakit = "nakit", Havale = "havale", Kart = "kart", Cek = "cek";
    private static readonly string[] Sekiller = [Nakit, Havale, Kart, Cek];

    public sealed record Odeme(int Id, DateTime Tarih, string? CariKod, string CariAd, string Sekil, decimal Tutar, string? HesapKod,
                               DateTime? CekVade, string? CekNo, string Aciklama, string Durum, int? MikroEvrakTip, int? MikroSira,
                               string Olusturan, DateTime Zaman, string? Odeyen, DateTime? OdemeZamani, int? SeriId = null, string? Tekrar = null);
    public sealed record Istek(DateTime Tarih, string? CariKod, string? CariAd, string Sekil, decimal Tutar, string? HesapKod,
                               DateTime? CekVade, string? CekNo, string? Aciklama, string? Tekrar = null, DateTime? TekrarBitis = null);
    public sealed record OdeIstek(string? HesapKod, DateTime? CekVade, string? CekNo, decimal? Tutar);
    public sealed record Bakiye(string CariKod, string CariAd, DateTime Tarih, decimal Tutar, decimal Oneri);

    private const string Secim = """
        SELECT o.Id, o.Tarih, o.CariKod, o.CariAd, o.Sekil, o.Tutar, o.HesapKod, o.CekVade, o.CekNo, o.Aciklama, o.Durum,
               o.MikroEvrakTip, o.MikroSira, ISNULL(k.AdSoyad, '') AS Olusturan, o.Zaman, d.AdSoyad AS Odeyen, o.OdemeZamani, o.SeriId, o.Tekrar
        FROM CariOdemeleri o
        LEFT JOIN Kullanicilar k ON k.Id = o.OlusturanId
        LEFT JOIN Kullanicilar d ON d.Id = o.OdeyenId
        """;

    public static void Map(WebApplication app)
    {
        var g = app.MapGroup("/api/cari-odeme").RequireYetki(Yetkiler.CariOdeme).WithTags("Cari ödeme listesi");

        // Ayın listesi; takvim haftaları tamamlamak için ayın ilk haftasından son haftasına kadar.
        g.MapGet("/", (DateTime bas, DateTime bit, Db db) =>
        {
            using var conn = db.App();
            return Results.Ok(conn.Query<Odeme>(Secim + " WHERE o.Tarih BETWEEN @bas AND @bit ORDER BY o.Tarih, o.Id", new { bas = bas.Date, bit = bit.Date }));
        });

        g.MapGet("/hesaplar", (Db db) =>
        {
            using var conn = db.Mikro();
            // Firmanın kredi kartları (Mikro: Firma kredi kartı tanımları). Mikro sürümüne göre tablo / sütun farkı olabileceğinden
            // ayrı okunur; okunamazsa sebebi ekranda görünür, kasa ve banka listesi yine gelir.
            List<KasaIslemleri.Hesap> kartlar = [];
            string? kartHatasi = null;
            try
            {
                kartlar = conn.Query<KasaIslemleri.Hesap>("""
                    SELECT fkk_kod AS Kod, LTRIM(RTRIM(fkk_isim)) + CASE WHEN ISNULL(fkk_kartno, '') = '' THEN '' ELSE ' · ' + RIGHT(fkk_kartno, 4) END AS Ad
                    FROM FIRMA_KREDI_KARTI_TANIMLARI WITH (NOLOCK)
                    WHERE ISNULL(fkk_iptal, 0) = 0
                    ORDER BY fkk_isim
                    """).ToList();
            }
            catch (Exception e) { kartHatasi = e.Message; }
            return Results.Ok(new
            {
                Kasalar = conn.Query<KasaIslemleri.Hesap>("SELECT kas_kod AS Kod, kas_isim AS Ad FROM KASALAR WITH (NOLOCK) WHERE ISNULL(kas_iptal, 0) = 0 ORDER BY kas_kod"),
                Bankalar = conn.Query<KasaIslemleri.Hesap>("SELECT ban_kod AS Kod, ban_ismi AS Ad FROM BANKALAR WITH (NOLOCK) WHERE ISNULL(ban_iptal, 0) = 0 ORDER BY ban_kod"),
                Kartlar = kartlar,
                KartHatasi = kartHatasi,
            });
        });

        // Tutar önerisi: seçilen günün bir önceki ayının son günündeki bakiye (ör. 28 Aralık → 30 Kasım sonu).
        g.MapGet("/bakiye", (string cari, DateTime tarih, Db db) =>
        {
            var gun = new DateTime(tarih.Year, tarih.Month, 1).AddDays(-1);
            using var conn = db.Mikro();
            var r = conn.QuerySingleOrDefault<(string Kod, string Ad, decimal Bakiye)?>("""
                SELECT c.cari_kod, c.cari_unvan1,
                       CAST(ISNULL((SELECT SUM(CASE WHEN h.cha_tip = 0 THEN h.cha_meblag ELSE -h.cha_meblag END)
                                    FROM CARI_HESAP_HAREKETLERI h WITH (NOLOCK)
                                    WHERE h.cha_cari_cins = 0 AND h.cha_kod = c.cari_kod AND ISNULL(h.cha_iptal, 0) = 0
                                      AND h.cha_tarihi < @sonraki), 0) AS decimal(18,2))
                FROM CARI_HESAPLAR c WITH (NOLOCK) WHERE c.cari_kod = @cari
                """, new { cari = cari.Trim(), sonraki = gun.AddDays(1) }) ?? throw new IslemHatasi($"Cari bulunamadı: {cari}");
            // Bakiye eksi = alacaklı cari (firmaya borcumuz): önerilen ödeme bu borç.
            return Results.Ok(new Bakiye(r.Kod, (r.Ad ?? "").Trim(), gun, r.Bakiye, r.Bakiye < 0 ? -r.Bakiye : 0));
        });

        // Tekrar: "hafta" (her hafta aynı gün), "2hafta", "ay" (her ay aynı gün; 31 olmayan ayda ayın son günü). Bitişe kadar her tarih
        // ayrı satır olur, SeriId ile bağlı kalır; tek tek değiştirilip ödenebilir, "bu ve sonrakileri sil" ile topluca silinir.
        g.MapPost("/", (Istek istek, ClaimsPrincipal user, Db db, IslemLogu log) =>
        {
            var d = Dogrula(db, istek);
            var tarihler = Tarihler(d.Tarih, istek.Tekrar, istek.TekrarBitis);
            using var conn = db.App();
            using var tx = conn.BeginTransaction();
            int? seri = null;
            var ilk = 0;
            foreach (var t in tarihler)
            {
                var vade = d.CekVade is { } v ? v.AddDays((t - d.Tarih).TotalDays) : (DateTime?)null;
                var id = conn.ExecuteScalar<int>("""
                    INSERT INTO CariOdemeleri (Tarih, CariKod, CariAd, Sekil, Tutar, HesapKod, CekVade, CekNo, Aciklama, OlusturanId, SeriId, Tekrar)
                    OUTPUT INSERTED.Id VALUES (@t, @CariKod, @CariAd, @Sekil, @Tutar, @HesapKod, @vade, @CekNo, @Aciklama, @kid, @seri, @tekrar)
                    """, new { t, d.CariKod, d.CariAd, d.Sekil, d.Tutar, d.HesapKod, vade, d.CekNo, Aciklama = d.Aciklama ?? "", kid = user.Id(), seri,
                               tekrar = tarihler.Count > 1 ? istek.Tekrar : null }, tx);
                if (tarihler.Count > 1 && seri is null)
                {
                    seri = id;
                    conn.Execute("UPDATE CariOdemeleri SET SeriId = @id WHERE Id = @id", new { id }, tx);
                }
                if (ilk == 0) ilk = id;
            }
            tx.Commit();
            log.Yaz(user.Id(), "cari_odeme_ekle", new { ilk, adet = tarihler.Count, istek });
            return Results.Ok(Oku(conn, ilk) with { });
        });

        g.MapPut("/{id:int}", (int id, Istek istek, ClaimsPrincipal user, Db db, IslemLogu log) =>
        {
            var d = Dogrula(db, istek);
            using var conn = db.App();
            var n = conn.Execute("""
                UPDATE CariOdemeleri SET Tarih = @Tarih, CariKod = @CariKod, CariAd = @CariAd, Sekil = @Sekil, Tutar = @Tutar,
                       HesapKod = @HesapKod, CekVade = @CekVade, CekNo = @CekNo, Aciklama = @Aciklama
                WHERE Id = @id AND Durum = 'plan'
                """, new { id, d.Tarih, d.CariKod, d.CariAd, d.Sekil, d.Tutar, d.HesapKod, d.CekVade, d.CekNo, Aciklama = d.Aciklama ?? "" });
            if (n == 0) throw new IslemHatasi("Ödenmiş ödeme değiştirilemez.");
            log.Yaz(user.Id(), "cari_odeme_degistir", new { id, istek });
            return Results.Ok(Oku(conn, id));
        });

        // sonrakiler=true: aynı seriden bu tarih ve sonrasındaki ödenmemiş satırlar da silinir.
        g.MapDelete("/{id:int}", (int id, bool? sonrakiler, ClaimsPrincipal user, Db db, IslemLogu log) =>
        {
            using var conn = db.App();
            var o = Oku(conn, id);
            if (o.Durum != "plan") throw new IslemHatasi("Ödenmiş ödeme silinemez (Mikro'daki evrakı Mikro'dan iptal edin).");
            var n = sonrakiler == true && o.SeriId is { } seri
                ? conn.Execute("DELETE FROM CariOdemeleri WHERE SeriId = @seri AND Tarih >= @t AND Durum = 'plan'", new { seri, t = o.Tarih })
                : conn.Execute("DELETE FROM CariOdemeleri WHERE Id = @id AND Durum = 'plan'", new { id });
            log.Yaz(user.Id(), "cari_odeme_sil", new { id, sonrakiler, n });
            return Results.Ok(new { silinen = n });
        });

        g.MapPost("/{id:int}/ode", (int id, OdeIstek istek, ClaimsPrincipal user, Db db, MikroYazici yazici, IConfiguration config, IslemLogu log) =>
        {
            var sonuc = Ode(db, yazici, config, user, id, istek);
            log.Yaz(user.Id(), "cari_odeme_ode", new { id, istek, sonuc = sonuc.Durum, sonuc.MikroEvrakTip, sonuc.MikroSira });
            return Results.Ok(sonuc);
        });
    }

    private static Odeme Oku(System.Data.IDbConnection conn, int id) =>
        conn.QuerySingleOrDefault<Odeme>(Secim + " WHERE o.Id = @id", new { id }) ?? throw new IslemHatasi("Ödeme bulunamadı.");

    private static Istek Dogrula(Db db, Istek i)
    {
        if (!Sekiller.Contains(i.Sekil)) throw new IslemHatasi("Ödeme tipi nakit, havale, kredi kartı ya da çek olmalı.");
        if (i.Tutar <= 0 || i.Tutar > 1_000_000_000) throw new IslemHatasi("Tutar sıfırdan büyük olmalı.");
        var kod = string.IsNullOrWhiteSpace(i.CariKod) ? null : i.CariKod.Trim();
        string ad;
        if (kod is not null)
        {
            using var m = db.Mikro();
            ad = m.ExecuteScalar<string?>("SELECT cari_unvan1 FROM CARI_HESAPLAR WITH (NOLOCK) WHERE cari_kod = @kod", new { kod })?.Trim()
                 ?? throw new IslemHatasi($"Cari Mikro'da bulunamadı: {kod}");
        }
        else
        {
            ad = i.CariAd?.Trim() ?? "";
            if (ad.Length == 0) throw new IslemHatasi("Cari seçin ya da adını yazın.");
        }
        return i with { Tarih = i.Tarih.Date, CariKod = kod, CariAd = Kes(ad, 127), Tutar = Math.Round(i.Tutar, 2),
                        HesapKod = string.IsNullOrWhiteSpace(i.HesapKod) ? null : i.HesapKod.Trim(),
                        CekNo = string.IsNullOrWhiteSpace(i.CekNo) ? null : Kes(i.CekNo.Trim(), 25), Aciklama = Kes(i.Aciklama?.Trim(), 200) };
    }

    public static Odeme Ode(Db db, MikroYazici yazici, IConfiguration config, ClaimsPrincipal user, int id, OdeIstek istek)
    {
        Odeme o;
        using (var conn = db.App()) o = Oku(conn, id);
        if (o.Durum != "plan") throw new IslemHatasi(o.Durum == "odendi" ? "Bu ödeme zaten yapılmış." : "Bu ödeme işleniyor.");
        var tutar = Math.Round(istek.Tutar ?? o.Tutar, 2);
        if (tutar <= 0) throw new IslemHatasi("Tutar sıfırdan büyük olmalı.");
        var hesap = string.IsNullOrWhiteSpace(istek.HesapKod) ? o.HesapKod : istek.HesapKod.Trim();
        var mikroya = o.CariKod is not null && o.Sekil != Kart;
        if (o.Sekil == Kart && string.IsNullOrEmpty(hesap)) throw new IslemHatasi("Ödemenin yapıldığı kredi kartını seçin.");
        if (mikroya && string.IsNullOrEmpty(hesap))
            throw new IslemHatasi(o.Sekil == Nakit ? "Ödemenin çıkacağı kasayı seçin." : "Ödemenin yapılacağı bankayı seçin.");
        var vade = (istek.CekVade ?? o.CekVade ?? DateTime.Today).Date;
        if (mikroya && o.Sekil == Cek && vade < DateTime.Today) throw new IslemHatasi("Çek vadesi bugünden önce olamaz.");

        using (var conn = db.App())
            if (conn.Execute("UPDATE CariOdemeleri SET Durum = 'yaziliyor' WHERE Id = @id AND Durum = 'plan'", new { id }) == 0)
                throw new IslemHatasi("Bu ödeme başka biri tarafından işleniyor.");
        int? evrakTip = null, sira = null;
        try
        {
            if (mikroya)
            {
                var aciklama = Kes(o.Aciklama.Length > 0 ? o.Aciklama : $"Ödeme listesi {id}", 127);
                var belge = $"CO-{id}";
                KasaIslemleri.TutarKontrol([tutar], DateTime.Today);
                if (o.Sekil == Nakit)
                {
                    var s = KasaIslemleri.Fis(yazici, new KasaIslemleri.FisIstek(KasaIslemleri.FisTuru.Odeme, hesap!, DateTime.Today, belge,
                        [new KasaIslemleri.FisSatiri(Mikro.CariCins.Cari, o.CariKod!, tutar, aciklama)]));
                    (evrakTip, sira) = (s.EvrakTip, s.Sira);
                }
                else if (o.Sekil == Havale)
                {
                    var s = KasaIslemleri.Tediye(yazici, new KasaIslemleri.TediyeIstek(o.CariKod!, DateTime.Today, belge,
                        [new KasaIslemleri.TediyeSatiri(hesap!, DateTime.Today, tutar, aciklama)]));
                    (evrakTip, sira) = (s.EvrakTip, s.Sira);
                }
                else
                {
                    var s = CekIslemleri.Cikis(yazici, CekIslemleri.CekKasasi(config), new CekIslemleri.CikisIstek(o.CariKod!, DateTime.Today, [],
                        [new CekIslemleri.FirmaCeki(hesap!, vade, tutar, string.IsNullOrWhiteSpace(istek.CekNo) ? o.CekNo : istek.CekNo.Trim())]));
                    (evrakTip, sira) = (s.EvrakTip, s.Sira);
                }
            }
        }
        catch
        {
            using var conn = db.App();
            conn.Execute("UPDATE CariOdemeleri SET Durum = 'plan' WHERE Id = @id AND Durum = 'yaziliyor'", new { id });
            throw;
        }
        using (var conn = db.App())
        {
            conn.Execute("""
                UPDATE CariOdemeleri SET Durum = 'odendi', Tutar = @tutar, HesapKod = @hesap, CekVade = @cekVade, OdeyenId = @kid,
                       OdemeZamani = SYSDATETIME(), MikroEvrakTip = @evrakTip, MikroSira = @sira
                WHERE Id = @id
                """, new { id, tutar, hesap, cekVade = o.Sekil == Cek ? vade : (DateTime?)null, kid = user.Id(), evrakTip, sira });
            return Oku(conn, id);
        }
    }

    private static List<DateTime> Tarihler(DateTime bas, string? tekrar, DateTime? bitis)
    {
        if (string.IsNullOrEmpty(tekrar) || tekrar == "yok") return [bas];
        if (tekrar is not ("hafta" or "2hafta" or "ay")) throw new IslemHatasi("Tekrar her hafta, iki haftada bir ya da her ay olmalı.");
        var son = (bitis ?? throw new IslemHatasi("Tekrarın bitiş tarihini seçin.")).Date;
        if (son < bas) throw new IslemHatasi("Bitiş tarihi ilk ödemeden önce olamaz.");
        if ((son - bas).TotalDays > 750) throw new IslemHatasi("Tekrar en fazla 2 yıl sürebilir.");
        var liste = new List<DateTime>();
        for (var i = 0; ; i++)
        {
            var t = tekrar == "ay"
                ? new DateTime(bas.Year, bas.Month, 1).AddMonths(i) is var m ? m.AddDays(Math.Min(bas.Day, DateTime.DaysInMonth(m.Year, m.Month)) - 1) : bas
                : bas.AddDays(i * (tekrar == "hafta" ? 7 : 14));
            if (t > son) break;
            liste.Add(t);
        }
        return liste;
    }

    private static string Kes(string? s, int n) => s is null ? "" : s.Length <= n ? s : s[..n];
}
