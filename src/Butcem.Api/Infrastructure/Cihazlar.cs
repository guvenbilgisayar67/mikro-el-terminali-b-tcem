using System.Security.Cryptography;
using Dapper;
using Microsoft.Extensions.Caching.Memory;

namespace Butcem.Api.Infrastructure;

/// <summary>
/// El terminali eşleştirme (ButcemApp.Cihazlar). Uygulama ilk açılışta rastgele bir cihaz kimliği üretir ve her istekte
/// X-Cihaz-Id ile gönderir; sunucu cihazı ilk görüşte "bekliyor" olarak kaydeder ve ekranda gösterilecek bir eşleştirme
/// kodu verir. Merkez panelde (Yönetim › Cihazlar) kodu karşılaştırıp cihazı onaylar ya da engeller.
/// En az bir cihaz onaylanınca kontrol açılır: yalnız onaylı cihazdan terminal girişi yapılır, onayı kaldırılan ya da
/// engellenen cihazın oturumu en geç 30 saniyede kapanır. Engellenen cihaz kontrol kapalıyken de giremez.
/// Uygulama silinip yeniden kurulursa yeni kimlik üretilir, cihaz yeniden onay ister.
/// </summary>
public static class Cihazlar
{
    public const string Baslik = "X-Cihaz-Id", ModelBaslik = "X-Cihaz-Model";

    public sealed record Cihaz(int Id, string CihazId, string Kod, string Model, string? Ad, string Durum, DateTime IlkGorulme,
                               DateTime? SonGorulme, string? SonIp, string? SonKullanici, string? Onaylayan, DateTime? OnayZamani);

    public sealed record Bilgi(string Durum, string Kod, string? Ad, bool Kontrol)
    {
        /// <summary>Bu cihazdan terminal girişi yapılabilir mi.</summary>
        public bool Izinli => Durum != "engelli" && (!Kontrol || Durum == "onayli");
    }

    private const string KontrolAnahtari = "cihaz_kontrol";
    private static string Anahtar(string id) => "cihaz:" + id;

    public static void Unut(IMemoryCache onbellek, string? cihazId = null)
    {
        onbellek.Remove(KontrolAnahtari);
        if (cihazId is not null) onbellek.Remove(Anahtar(cihazId));
    }

    /// <summary>
    /// İstek el terminalinden mi: uygulama X-Cihaz: terminal gönderir; eski sürümler göndermediği için Android'in kendi
    /// HTTP istemcisinin kimliği (Dalvik/...) de terminal sayılır. Tarayıcı bu kimliği göndermez.
    /// </summary>
    public static bool TerminalMi(HttpRequest req) =>
        req.Headers["X-Cihaz"].ToString() == "terminal" || req.Headers.UserAgent.ToString().StartsWith("Dalvik/", StringComparison.Ordinal);

    /// <summary>İstekteki cihaz kimliği (geçersizse null).</summary>
    public static string? Kimlik(HttpRequest req)
    {
        var s = req.Headers[Baslik].ToString().Trim();
        return s.Length is >= 16 and <= 64 && s.All(c => char.IsAsciiLetterOrDigit(c) || c == '-') ? s : null;
    }

    private static bool KontrolAcik(Db db, IMemoryCache onbellek) =>
        onbellek.GetOrCreate(KontrolAnahtari, e =>
        {
            e.AbsoluteExpirationRelativeToNow = TimeSpan.FromSeconds(30);
            using var conn = db.App();
            return conn.ExecuteScalar<int>("SELECT CASE WHEN EXISTS (SELECT 1 FROM Cihazlar WHERE Durum = 'onayli') THEN 1 ELSE 0 END") == 1;
        });

    /// <summary>Cihazı kaydeder (ilk görüşte "bekliyor") ve son görülme bilgisini günceller.</summary>
    public static Bilgi Kaydet(Db db, IMemoryCache onbellek, HttpRequest req, string cihazId, string? kullanici)
    {
        var model = req.Headers[ModelBaslik].ToString().Trim();
        if (model.Length > 100) model = model[..100];
        var ip = MagazaAglari.Yazi(req.HttpContext.Connection.RemoteIpAddress);
        using var conn = db.App();
        var kod = $"{RandomNumberGenerator.GetInt32(1000, 10000)}-{RandomNumberGenerator.GetInt32(1000, 10000)}";
        var r = conn.QuerySingle<(string Durum, string Kod, string? Ad)>("""
            MERGE Cihazlar WITH (HOLDLOCK) AS h
            USING (SELECT @cihazId AS CihazId) AS k ON h.CihazId = k.CihazId
            WHEN MATCHED THEN UPDATE SET SonGorulme = SYSDATETIME(), SonIp = @ip, Model = CASE WHEN @model = '' THEN h.Model ELSE @model END,
                                         SonKullanici = ISNULL(@kullanici, h.SonKullanici)
            WHEN NOT MATCHED THEN INSERT (CihazId, Kod, Model, SonGorulme, SonIp, SonKullanici)
                                  VALUES (@cihazId, @kod, @model, SYSDATETIME(), @ip, @kullanici)
            OUTPUT inserted.Durum, inserted.Kod, inserted.Ad;
            """, new { cihazId, kod, model, ip, kullanici });
        return new Bilgi(r.Durum, r.Kod, r.Ad, KontrolAcik(db, onbellek));
    }

    /// <summary>Oturum sürerken: cihaz hâlâ izinli mi (30 sn önbellek).</summary>
    public static bool Izinli(Db db, IMemoryCache onbellek, string? cihazId)
    {
        var kontrol = KontrolAcik(db, onbellek);
        if (cihazId is null) return !kontrol;
        var durum = onbellek.GetOrCreate(Anahtar(cihazId), e =>
        {
            e.AbsoluteExpirationRelativeToNow = TimeSpan.FromSeconds(30);
            using var conn = db.App();
            return conn.ExecuteScalar<string?>("SELECT Durum FROM Cihazlar WHERE CihazId = @cihazId", new { cihazId }) ?? "";
        });
        return durum != "engelli" && (!kontrol || durum == "onayli");
    }

    public static List<Cihaz> Liste(Db db)
    {
        using var conn = db.App();
        return conn.Query<Cihaz>("""
            SELECT c.Id, c.CihazId, c.Kod, c.Model, c.Ad, c.Durum, c.IlkGorulme, c.SonGorulme, c.SonIp, c.SonKullanici,
                   k.AdSoyad AS Onaylayan, c.OnayZamani
            FROM Cihazlar c LEFT JOIN Kullanicilar k ON k.Id = c.OnaylayanId
            ORDER BY CASE c.Durum WHEN 'bekliyor' THEN 0 WHEN 'onayli' THEN 1 ELSE 2 END, c.SonGorulme DESC
            """).ToList();
    }
}
