using System.Security.Claims;
using Butcem.Api.Infrastructure;
using Dapper;

namespace Butcem.Api.Features;

/// <summary>
/// Hareket görmeyen stoklar: stoğu olan (STOK_HAREKETLERI_OZET, sayım ve maliyet satırları hariç) ama verilen aralıkta hiç
/// satılmamış ürünler. Satış = depodan çıkan satış faturası / irsaliyesi (sth_tip 1, evrak tipi 4 ya da 1), iadeler ve iptaller hariç.
/// Tedarikçi: ürünün son alışının carisi, alışı yoksa stok kartındaki satıcı (sto_sat_cari_kod).
/// Stok değeri: stok × son alış fiyatı (iskontolu, KDV hariç).
/// </summary>
public static class HareketsizStok
{
    public sealed record Satir(string Kod, string Barkod, string Ad, string Birim, string Anagrup, decimal Stok, decimal? SonAlis,
                               decimal? Deger, DateTime? SonSatis, DateTime? SonGiris, string CariKod, string CariAd, int? Gun);
    public sealed record Cari(string CariKod, string CariAd, int Urun, decimal Deger, DateTime? EnEskiSatis);
    public sealed record Sonuc(DateTime Bas, DateTime Bit, int Urun, decimal Deger, List<Satir> Satirlar, List<Cari> Cariler);

    private sealed record Ham(string Kod, string Barkod, string Ad, string Birim, string Anagrup, decimal Stok, DateTime? SonSatis,
                              DateTime? SonGiris, decimal? SonAlis, string? AlisCari, string? SaticiCari);

    public static void Map(WebApplication app)
    {
        app.MapGet("/api/hareketsiz-stok", (DateTime bas, DateTime? bit, int? depo, string? cari, ClaimsPrincipal user, Db db) =>
        {
            if (user.MagazaKullanicisi()) depo = user.Depo();
            var b = bas.Date;
            var e = (bit ?? DateTime.Today).Date;
            if (e < b) throw new IslemHatasi("Bitiş tarihi başlangıçtan önce olamaz.");
            using var conn = db.Mikro();
            return Results.Ok(Hesapla(conn, b, e, depo, string.IsNullOrWhiteSpace(cari) ? null : cari.Trim()));
        }).RequireYetki(Yetkiler.Karlilik).WithTags("Raporlar");
    }

    public static Sonuc Hesapla(System.Data.IDbConnection conn, DateTime bas, DateTime bit, int? depo, string? cari)
    {
        var ham = conn.Query<Ham>("""
            WITH stok AS (
                SELECT o.sho_StokKodu AS kod, SUM(o.sho_GirisNormal + o.sho_GirisIade - o.sho_CikisNormal - o.sho_CikisIade) AS miktar
                FROM STOK_HAREKETLERI_OZET o WITH (NOLOCK)
                WHERE (@depo IS NULL OR o.sho_Depo = @depo) AND o.sho_HareketCins NOT IN (9, 15)
                GROUP BY o.sho_StokKodu
                HAVING SUM(o.sho_GirisNormal + o.sho_GirisIade - o.sho_CikisNormal - o.sho_CikisIade) > 0.0001
            ),
            satan AS (
                SELECT DISTINCT h.sth_stok_kod AS kod
                FROM STOK_HAREKETLERI h WITH (NOLOCK)
                WHERE h.sth_tarih >= @bas AND h.sth_tarih < @bitSonrasi AND h.sth_tip = 1 AND h.sth_evraktip IN (1, 4)
                  AND h.sth_normal_iade = 0 AND ISNULL(h.sth_iptal, 0) = 0 AND (@depo IS NULL OR h.sth_cikis_depo_no = @depo)
            ),
            olu AS (
                SELECT s.kod, s.miktar FROM stok s
                JOIN STOKLAR st WITH (NOLOCK) ON st.sto_kod = s.kod
                WHERE ISNULL(st.sto_pasif_fl, 0) = 0 AND s.kod NOT LIKE 'F.FARK%' -- fiyat farkı muhasebe kartları
                  AND NOT EXISTS (SELECT 1 FROM satan x WHERE x.kod = s.kod)
            ),
            hareket AS (
                -- Ölü ürünlerin hareketleri az olduğundan son satış ve son alış tek geçişte bulunur.
                SELECT h.sth_stok_kod AS kod, h.sth_tarih AS tarih, h.sth_create_date AS zaman, h.sth_cari_kodu AS cari,
                       CASE WHEN h.sth_tip = 0 THEN 1 ELSE 0 END AS alis,
                       CASE WHEN h.sth_tip = 0 THEN (h.sth_tutar - h.sth_iskonto1 - h.sth_iskonto2 - h.sth_iskonto3
                            - h.sth_iskonto4 - h.sth_iskonto5 - h.sth_iskonto6) / NULLIF(h.sth_miktar, 0) END AS fiyat
                FROM STOK_HAREKETLERI h WITH (NOLOCK)
                JOIN olu o ON o.kod = h.sth_stok_kod
                WHERE h.sth_normal_iade = 0 AND ISNULL(h.sth_iptal, 0) = 0 AND h.sth_miktar > 0
                  AND ((h.sth_tip = 1 AND h.sth_evraktip IN (1, 4) AND (@depo IS NULL OR h.sth_cikis_depo_no = @depo))
                    OR (h.sth_tip = 0 AND h.sth_evraktip IN (3, 13)))
            ),
            son AS (
                SELECT kod,
                       MAX(CASE WHEN alis = 0 THEN tarih END) AS sonSatis,
                       MAX(CASE WHEN alis = 1 THEN tarih END) AS sonGiris
                FROM hareket GROUP BY kod
            ),
            sonAlis AS (
                SELECT kod, cari, fiyat FROM (
                    SELECT kod, cari, fiyat, ROW_NUMBER() OVER (PARTITION BY kod ORDER BY tarih DESC, zaman DESC) AS r
                    FROM hareket WHERE alis = 1
                ) x WHERE r = 1
            )
            SELECT o.kod AS Kod,
                   ISNULL((SELECT TOP 1 b.bar_kodu FROM BARKOD_TANIMLARI b WITH (NOLOCK) WHERE b.bar_stokkodu = o.kod), o.kod) AS Barkod,
                   st.sto_isim AS Ad, ISNULL(st.sto_birim1_ad, '') AS Birim, ISNULL(g.san_isim, '(grupsuz)') AS Anagrup,
                   CAST(o.miktar AS decimal(18,3)) AS Stok, s.sonSatis AS SonSatis, s.sonGiris AS SonGiris,
                   CAST(a.fiyat AS decimal(18,4)) AS SonAlis, a.cari AS AlisCari, NULLIF(st.sto_sat_cari_kod, '') AS SaticiCari
            FROM olu o
            JOIN STOKLAR st WITH (NOLOCK) ON st.sto_kod = o.kod
            LEFT JOIN STOK_ANA_GRUPLARI g WITH (NOLOCK) ON g.san_kod = st.sto_anagrup_kod
            LEFT JOIN son s ON s.kod = o.kod
            LEFT JOIN sonAlis a ON a.kod = o.kod
            OPTION (RECOMPILE)
            """, new { bas, bitSonrasi = bit.AddDays(1), depo }, commandTimeout: 300).ToList();

        var kodlar = ham.Select(h => h.AlisCari ?? h.SaticiCari).Where(k => !string.IsNullOrEmpty(k)).Distinct().ToList();
        var adlar = new Dictionary<string, string>();
        foreach (var parca in kodlar.Chunk(1000))
            foreach (var (k, a) in conn.Query<(string, string)>("SELECT cari_kod, cari_unvan1 FROM CARI_HESAPLAR WITH (NOLOCK) WHERE cari_kod IN @parca", new { parca }))
                adlar[k] = (a ?? "").Trim();

        var bugun = DateTime.Today;
        var satirlar = ham.Select(h =>
        {
            var ck = h.AlisCari ?? h.SaticiCari ?? "";
            var deger = h.SonAlis is > 0 ? Math.Round(h.Stok * h.SonAlis.Value, 2) : (decimal?)null;
            var son = h.SonSatis ?? h.SonGiris;
            return new Satir(h.Kod, h.Barkod.Trim(), (h.Ad ?? "").Trim(), h.Birim.Trim(), h.Anagrup.Trim(), h.Stok,
                             h.SonAlis is > 0 ? Math.Round(h.SonAlis.Value, 4) : null, deger, h.SonSatis, h.SonGiris, ck,
                             adlar.GetValueOrDefault(ck, ck == "" ? "(tedarikçisi bilinmiyor)" : ck), son is { } t ? (int)(bugun - t).TotalDays : null);
        })
        .Where(s => cari is null || s.CariKod == cari)
        .OrderByDescending(s => s.Deger ?? 0).ThenBy(s => s.Ad)
        .ToList();

        var cariler = satirlar.GroupBy(s => s.CariKod)
            .Select(g => new Cari(g.Key, g.First().CariAd, g.Count(), g.Sum(s => s.Deger ?? 0), g.Min(s => s.SonSatis)))
            .OrderByDescending(c => c.Deger).ToList();
        return new Sonuc(bas, bit, satirlar.Count, satirlar.Sum(s => s.Deger ?? 0), satirlar, cariler);
    }
}
