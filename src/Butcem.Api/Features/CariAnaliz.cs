using System.Security.Claims;
using Butcem.Api.Infrastructure;
using Dapper;

namespace Butcem.Api.Features;

/// <summary>
/// Tedarikçi (cari) analizi, dönem için: ondan yapılan alış ve iade, firmaya kesilen fiyat farkı faturaları ("artılar": satış
/// faturasında F.FARKI ile başlayan stok kodları, sth_cari_kodu = tedarikçi; gerçek veride F.FARKI1 320.* carilere kesiliyor)
/// ve bugünkü cari bakiye. Tedarikçi: kodu CariAnaliz:TedarikciOnEki (varsayılan "320.") ile başlayan, dönemde alışı olan cari.
/// Ürünlerinin satışından kalan kâr panelde /api/karlilik?kirilim=Tedarikci ile aynı ekranda birleştirilir.
/// </summary>
public static class CariAnaliz
{
    public sealed record Satir(string CariKod, string CariAd, decimal Alis, decimal Iade, decimal Arti, int ArtiFatura, decimal Bakiye);

    private sealed record Tutar(string Cari, decimal Alis, decimal Iade, decimal Arti, int ArtiFatura);

    public static void Map(WebApplication app)
    {
        app.MapGet("/api/cari-analiz", (DateOnly bas, DateOnly bit, int? depo, ClaimsPrincipal user, Db db, IConfiguration config) =>
        {
            if (bit < bas) return Results.BadRequest("Bitiş tarihi başlangıçtan önce olamaz.");
            if (bit.DayNumber - bas.DayNumber > 400) return Results.BadRequest("En fazla 400 günlük aralık sorgulanabilir.");
            if (user.MagazaKullanicisi()) depo = user.Depo();
            using var conn = db.Mikro();
            var tutarlar = conn.Query<Tutar>("""
                SELECT h.sth_cari_kodu AS Cari,
                       CAST(SUM(CASE WHEN h.sth_tip = 0 AND h.sth_normal_iade = 0 THEN net END) AS decimal(18,2)) AS Alis,
                       CAST(SUM(CASE WHEN h.sth_tip = 1 AND h.sth_normal_iade = 1 THEN net END) AS decimal(18,2)) AS Iade,
                       CAST(SUM(CASE WHEN h.sth_tip = 1 AND h.sth_normal_iade = 0 AND h.sth_evraktip = 4 AND h.sth_stok_kod LIKE @arti THEN net END) AS decimal(18,2)) AS Arti,
                       COUNT(DISTINCT CASE WHEN h.sth_tip = 1 AND h.sth_normal_iade = 0 AND h.sth_evraktip = 4 AND h.sth_stok_kod LIKE @arti
                                           THEN CONCAT(h.sth_evrakno_seri, '|', h.sth_evrakno_sira) END) AS ArtiFatura
                FROM STOK_HAREKETLERI h WITH (NOLOCK)
                CROSS APPLY (SELECT h.sth_tutar - h.sth_iskonto1 - h.sth_iskonto2 - h.sth_iskonto3 - h.sth_iskonto4
                                    - h.sth_iskonto5 - h.sth_iskonto6 AS net) n
                WHERE h.sth_tarih >= @bas AND h.sth_tarih < @bitSonrasi AND ISNULL(h.sth_iptal, 0) = 0 AND h.sth_cari_kodu LIKE @onEk
                  AND ((h.sth_tip = 0 AND h.sth_evraktip IN (3, 13) AND h.sth_normal_iade = 0 AND (@depo IS NULL OR h.sth_giris_depo_no = @depo))
                    OR (h.sth_tip = 1 AND h.sth_normal_iade = 1 AND h.sth_evraktip IN (1, 4) AND (@depo IS NULL OR h.sth_cikis_depo_no = @depo))
                    OR (h.sth_tip = 1 AND h.sth_normal_iade = 0 AND h.sth_evraktip = 4 AND h.sth_stok_kod LIKE @arti))
                GROUP BY h.sth_cari_kodu
                """, new { bas = bas.ToDateTime(TimeOnly.MinValue), bitSonrasi = bit.AddDays(1).ToDateTime(TimeOnly.MinValue), depo,
                      onEk = (config["CariAnaliz:TedarikciOnEki"] ?? "320.") + "%", arti = (config["CariAnaliz:FiyatFarkiStok"] ?? "F.FARK") + "%" },
                commandTimeout: 300).ToList();
            // Dönemde alışı ya da iadesi olan tedarikçiler.
            var tedarikci = tutarlar.Where(t => t.Alis != 0 || t.Iade != 0).ToList();
            var kodlar = tedarikci.Select(t => t.Cari).ToList();
            var bilgi = new Dictionary<string, (string Ad, decimal Bakiye)>();
            foreach (var parca in kodlar.Chunk(1000))
                foreach (var r in conn.Query<(string Kod, string Ad, decimal Bakiye)>("""
                    SELECT c.cari_kod, c.cari_unvan1,
                           CAST(ISNULL((SELECT SUM(CASE WHEN h.cha_tip = 0 THEN h.cha_meblag ELSE -h.cha_meblag END)
                                        FROM CARI_HESAP_HAREKETLERI h WITH (NOLOCK)
                                        WHERE h.cha_cari_cins = 0 AND h.cha_kod = c.cari_kod AND ISNULL(h.cha_iptal, 0) = 0), 0) AS decimal(18,2))
                    FROM CARI_HESAPLAR c WITH (NOLOCK) WHERE c.cari_kod IN @parca
                    """, new { parca }, commandTimeout: 120))
                    bilgi[r.Kod] = ((r.Ad ?? "").Trim(), r.Bakiye);
            return Results.Ok(tedarikci.Select(t => new Satir(t.Cari, bilgi.GetValueOrDefault(t.Cari).Ad ?? t.Cari, t.Alis, t.Iade, t.Arti, t.ArtiFatura,
                                                              bilgi.GetValueOrDefault(t.Cari).Bakiye))
                                       .OrderByDescending(s => s.Alis).ToList());
        }).RequireYetki(Yetkiler.Karlilik).WithTags("Raporlar");
    }
}
