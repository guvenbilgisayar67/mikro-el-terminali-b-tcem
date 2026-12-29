using System.Security.Claims;
using Butcem.Api.Infrastructure;
using Dapper;

namespace Butcem.Api.Features;

/// <summary>
/// Cariye ödeme talebi. Mağaza (el terminali) cariye yaptığı / yapacağı ödemeyi bildirir; talep Mikro'ya yazılmadan
/// ButcemApp.OdemeTalepleri'nde bekler. Ödeme onay yetkisi olan kişi (patron) tutarı ve kasayı / bankayı düzeltip
/// onaylayınca panelin kasa işlemleriyle aynı yapıda Mikro'ya yazılır:
///   nakit  → kasa ödeme fişi (evrak tipi 65, cari borç, kasadan çıkış; KasaIslemleri.Fis)
///   havale → tediye makbuzu (evrak tipi 64, havale emri ODEME_EMIRLERI; KasaIslemleri.Tediye)
/// Terminalde cari bakiyesi gösterilmez; bakiye yalnız onay listesinde döner.
/// Mağazanın varsayılan kasası: appsettings "Odeme:DepoKasalari": { "4": "kasa kodu" }.
/// </summary>
public static class OdemeTalepleri
{
    public static class Durumlar { public const string Bekliyor = "bekliyor", Onaylandi = "onaylandi", Reddedildi = "reddedildi"; }
    public const string Nakit = "nakit", Havale = "havale";

    public sealed record Istek(int Depo, string CariKod, string Sekil, decimal Tutar, string? Aciklama);
    /// <summary>Seri / Sira: fotoğrafın klasörü (odeme/ODM_{id}) için.</summary>
    public sealed record Sonuc(int Id, string Seri, int Sira);

    public sealed record Ozet(int Id, int Depo, string DepoAdi, string CariKod, string CariAd, string Sekil, decimal Tutar, string Aciklama,
                              string Durum, string Olusturan, DateTime Zaman, string? Onaylayan, DateTime? OnayZamani, string? RedSebebi,
                              decimal? OnayTutar, string? HesapKod, int? MikroEvrakTip, int? MikroSira)
    {
        /// <summary>Yalnız onay yetkisi olana: Mikro'daki cari bakiye (borç − alacak; eksi: cariye borçluyuz).</summary>
        public decimal? Bakiye { get; init; }
        /// <summary>Onay ekranında önerilen kasa (nakit) ya da banka (havale).</summary>
        public string? VarsayilanHesap { get; init; }
    }

    public sealed record OnayIstek(decimal? Tutar, string? Sekil, string? HesapKod, string? Aciklama);
    public sealed record RedIstek(string? Sebep);

    public const string Seri = "ODM";

    public static void Map(WebApplication app)
    {
        var g = app.MapGroup("/api/odeme-talep").RequireYetki(Yetkiler.OdemeTalep, Yetkiler.OdemeOnay).WithTags("Ödeme talebi");

        g.MapPost("/", (Istek istek, HttpRequest req, ClaimsPrincipal user, Db db, IslemLogu log) =>
        {
            user.DepoYetkisi(istek.Depo);
            return TekrarKoruma.Calistir(req, db, "odeme_talep", user.Id(), () =>
            {
                var sonuc = Olustur(db, user, istek);
                log.Yaz(user.Id(), "odeme_talep", new { istek, sonuc });
                return sonuc;
            });
        });

        // Mağaza kullanıcısı kendi deposununkileri görür; bakiye yalnız onay yetkisi olana.
        g.MapGet("/", (string? durum, int? depo, DateTime? bas, ClaimsPrincipal user, Db db, IConfiguration config) =>
        {
            if (user.MagazaKullanicisi()) depo = user.Depo();
            using var conn = db.App();
            var liste = conn.Query<Ozet>(OzetSql + "\n" + """
                WHERE (@durum IS NULL OR t.Durum = @durum) AND (@depo IS NULL OR t.Depo = @depo) AND t.Zaman >= @bas
                ORDER BY CASE t.Durum WHEN 'bekliyor' THEN 0 ELSE 1 END, t.Zaman DESC
                """, new { durum = string.IsNullOrWhiteSpace(durum) ? null : durum, depo, bas = (bas ?? DateTime.Today.AddDays(-60)).Date })
                .ToList();
            return Results.Ok(Tamamla(db, config, user, liste));
        });

        g.MapPost("/{id:int}/onayla", (int id, OnayIstek istek, ClaimsPrincipal user, Db db, MikroYazici yazici, IslemLogu log) =>
        {
            var sonuc = Onayla(db, yazici, user, id, istek);
            log.Yaz(user.Id(), "odeme_onay", new { id, istek, sonuc });
            return Results.Ok(sonuc);
        }).RequireYetki(Yetkiler.OdemeOnay);

        // Onay ekranı: ödemenin çıkacağı kasalar ve havale bankaları.
        g.MapGet("/hesaplar", (Db db) =>
        {
            using var conn = db.Mikro();
            return Results.Ok(new
            {
                Kasalar = conn.Query<KasaIslemleri.Hesap>("SELECT kas_kod AS Kod, kas_isim AS Ad FROM KASALAR WITH (NOLOCK) WHERE ISNULL(kas_iptal, 0) = 0 ORDER BY kas_kod").ToList(),
                Bankalar = conn.Query<KasaIslemleri.Hesap>("SELECT ban_kod AS Kod, ban_ismi AS Ad FROM BANKALAR WITH (NOLOCK) WHERE ISNULL(ban_iptal, 0) = 0 ORDER BY ban_kod").ToList(),
            });
        }).RequireYetki(Yetkiler.OdemeOnay);

        g.MapPost("/{id:int}/reddet", (int id, RedIstek istek, ClaimsPrincipal user, Db db, IslemLogu log) =>
        {
            using var conn = db.App();
            var n = conn.Execute("""
                UPDATE OdemeTalepleri SET Durum = 'reddedildi', OnaylayanId = @kid, OnayZamani = SYSDATETIME(), RedSebebi = @sebep
                WHERE Id = @id AND Durum = 'bekliyor'
                """, new { id, kid = user.Id(), sebep = Kes(istek.Sebep?.Trim(), 200) });
            if (n == 0) throw new IslemHatasi("Ödeme bekleyen durumda değil.");
            log.Yaz(user.Id(), "odeme_red", new { id, istek });
            return Results.Ok();
        }).RequireYetki(Yetkiler.OdemeOnay);
    }

    private const string OzetSql = """
        SELECT t.Id, t.Depo, CAST('' AS nvarchar(60)) AS DepoAdi, t.CariKod, t.CariAd, t.Sekil, t.Tutar, ISNULL(t.Aciklama, '') AS Aciklama,
               t.Durum, ISNULL(k.AdSoyad, '') AS Olusturan, t.Zaman, o.AdSoyad AS Onaylayan, t.OnayZamani, t.RedSebebi,
               t.OnayTutar, t.HesapKod, t.MikroEvrakTip, t.MikroSira
        FROM OdemeTalepleri t
        LEFT JOIN Kullanicilar k ON k.Id = t.OlusturanId
        LEFT JOIN Kullanicilar o ON o.Id = t.OnaylayanId
        """;

    private static string? Kes(string? s, int n) => s is null ? null : s.Length <= n ? s : s[..n];

    private static List<Ozet> Tamamla(Db db, IConfiguration config, ClaimsPrincipal user, List<Ozet> liste)
    {
        if (liste.Count == 0) return liste;
        using var m = db.Mikro();
        var adlar = m.Query<(int No, string Ad)>("SELECT dep_no, dep_adi FROM DEPOLAR WITH (NOLOCK)").ToDictionary(x => x.No, x => x.Ad?.Trim() ?? "");
        var onaylayabilir = user.HasClaim(Yetkiler.YetkiClaim, Yetkiler.OdemeOnay);
        Dictionary<string, decimal> bakiyeler = [];
        if (onaylayabilir)
        {
            var kodlar = liste.Where(o => o.Durum == Durumlar.Bekliyor).Select(o => o.CariKod).Distinct().ToList();
            if (kodlar.Count > 0)
                bakiyeler = m.Query<(string Kod, decimal Bakiye)>("""
                    SELECT cha_kod, CAST(SUM(CASE WHEN cha_tip = 0 THEN cha_meblag ELSE -cha_meblag END) AS decimal(18,2))
                    FROM CARI_HESAP_HAREKETLERI WITH (NOLOCK)
                    WHERE cha_cari_cins = 0 AND cha_kod IN @kodlar AND ISNULL(cha_iptal, 0) = 0
                    GROUP BY cha_kod
                    """, new { kodlar }).ToDictionary(x => x.Kod, x => x.Bakiye);
        }
        return liste.Select(o => o with { DepoAdi = adlar.GetValueOrDefault(o.Depo, "") } with
        {
            Bakiye = onaylayabilir && o.Durum == Durumlar.Bekliyor ? bakiyeler.GetValueOrDefault(o.CariKod) : null,
            VarsayilanHesap = onaylayabilir && o.Durum == Durumlar.Bekliyor && o.Sekil == Nakit ? config[$"Odeme:DepoKasalari:{o.Depo}"] : null,
        }).ToList();
    }

    public static Sonuc Olustur(Db db, ClaimsPrincipal user, Istek istek)
    {
        if (istek.Sekil is not (Nakit or Havale)) throw new IslemHatasi("Ödeme şekli nakit ya da havale olmalı.");
        if (istek.Tutar <= 0) throw new IslemHatasi("Tutar sıfırdan büyük olmalı.");
        if (istek.Tutar > 100_000_000) throw new IslemHatasi("Tutar çok büyük.");
        if (string.IsNullOrWhiteSpace(istek.CariKod)) throw new IslemHatasi("Cari seçin.");
        string cariAd;
        using (var m = db.Mikro())
            cariAd = m.ExecuteScalar<string?>("SELECT cari_unvan1 FROM CARI_HESAPLAR WITH (NOLOCK) WHERE cari_kod = @kod", new { kod = istek.CariKod.Trim() })?.Trim()
                     ?? throw new IslemHatasi($"Cari bulunamadı: {istek.CariKod}");
        using var conn = db.App();
        var id = conn.ExecuteScalar<int>("""
            INSERT INTO OdemeTalepleri (Depo, CariKod, CariAd, Sekil, Tutar, Aciklama, OlusturanId)
            OUTPUT INSERTED.Id VALUES (@Depo, @kod, @ad, @Sekil, @Tutar, @aciklama, @kid)
            """, new { istek.Depo, kod = istek.CariKod.Trim(), ad = Kes(cariAd, 127), istek.Sekil, Tutar = Math.Round(istek.Tutar, 2),
                       aciklama = Kes(istek.Aciklama?.Trim(), 200), kid = user.Id() });
        return new Sonuc(id, Seri, id);
    }

    /// <summary>
    /// Talep kilitlenir (aynı anda iki onay Mikro'ya iki evrak yazmasın diye durum 'yaziliyor' yapılır), Mikro'ya yazılır,
    /// sonra 'onaylandi' olur. Mikro yazımı hata verirse talep yeniden 'bekliyor' olur.
    /// </summary>
    public static KasaIslemleri.Sonuc Onayla(Db db, MikroYazici yazici, ClaimsPrincipal user, int id, OnayIstek istek)
    {
        Ozet t;
        using (var conn = db.App())
            t = conn.QuerySingleOrDefault<Ozet>(OzetSql + " WHERE t.Id = @id", new { id }) ?? throw new IslemHatasi("Ödeme talebi bulunamadı.");
        if (t.Durum != Durumlar.Bekliyor) throw new IslemHatasi("Bu ödeme zaten " + (t.Durum == Durumlar.Onaylandi ? "onaylanmış." : t.Durum == Durumlar.Reddedildi ? "reddedilmiş." : "işleniyor."));
        user.DepoYetkisi(t.Depo);
        var tutar = Math.Round(istek.Tutar ?? t.Tutar, 2);
        var sekil = string.IsNullOrWhiteSpace(istek.Sekil) ? t.Sekil : istek.Sekil;
        if (sekil is not (Nakit or Havale)) throw new IslemHatasi("Ödeme şekli nakit ya da havale olmalı.");
        var hesap = istek.HesapKod?.Trim() ?? "";
        if (hesap.Length == 0) throw new IslemHatasi(sekil == Nakit ? "Ödemenin çıkacağı kasayı seçin." : "Havalenin yapılacağı bankayı seçin.");
        var aciklama = Kes(string.IsNullOrWhiteSpace(istek.Aciklama) ? $"{t.DepoAdi} ödeme {id}" + (t.Aciklama.Length > 0 ? " · " + t.Aciklama : "") : istek.Aciklama.Trim(), 127);
        KasaIslemleri.TutarKontrol([tutar], DateTime.Today);

        using (var conn = db.App())
            if (conn.Execute("UPDATE OdemeTalepleri SET Durum = 'yaziliyor' WHERE Id = @id AND Durum = 'bekliyor'", new { id }) == 0)
                throw new IslemHatasi("Bu ödeme başka biri tarafından işleniyor.");
        KasaIslemleri.Sonuc sonuc;
        try
        {
            var belge = $"ODEME-{id}";
            sonuc = sekil == Nakit
                ? KasaIslemleri.Fis(yazici, new KasaIslemleri.FisIstek(KasaIslemleri.FisTuru.Odeme, hesap, DateTime.Today, belge,
                    [new KasaIslemleri.FisSatiri(Mikro.CariCins.Cari, t.CariKod, tutar, aciklama)]))
                : KasaIslemleri.Tediye(yazici, new KasaIslemleri.TediyeIstek(t.CariKod, DateTime.Today, belge,
                    [new KasaIslemleri.TediyeSatiri(hesap, DateTime.Today, tutar, aciklama)]));
        }
        catch
        {
            using var conn = db.App();
            conn.Execute("UPDATE OdemeTalepleri SET Durum = 'bekliyor' WHERE Id = @id AND Durum = 'yaziliyor'", new { id });
            throw;
        }
        using (var conn = db.App())
            conn.Execute("""
                UPDATE OdemeTalepleri SET Durum = 'onaylandi', OnaylayanId = @kid, OnayZamani = SYSDATETIME(), OnayTutar = @tutar,
                       Sekil = @sekil, HesapKod = @hesap, MikroEvrakTip = @EvrakTip, MikroSira = @Sira
                WHERE Id = @id
                """, new { id, kid = user.Id(), tutar, sekil, hesap, sonuc.EvrakTip, sonuc.Sira });
        return sonuc;
    }
}
