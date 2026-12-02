using System.Data;
using System.Security.Claims;
using Butcem.Api.Infrastructure;
using Dapper;

namespace Butcem.Api.Features;

/// <summary>
/// Tedarikçiye sipariş (panel): önce tedarikçi ve mağazalar seçilir, yalnız o tedarikçinin ürünleri hesaplanır (hızlı).
/// Tedarikçinin ürünü: son 1 yılda bu cariden alış faturası / irsaliyesiyle gelen ya da stok kartında satıcı carisi bu cari olan,
/// pasif ya da siparişi durdurulmuş olmayan ürün.
/// Her mağaza için: stok, açık sipariş, haftalık (7 gün) ve aylık (30 gün) net satış, öneri. Sipariş koli ya da adet girilir;
/// Mikro'ya adet yazılır (SIPARISLER, mağaza başına ayrı evrak, mağazanın serisiyle). Koli içi ButcemApp.UrunKoliIci'de tutulur.
/// "Kaydet ve mail at": evraklar kaydedilir, tedarikçiye tek e-posta gider (her mağazanın siparişi ayrı PDF ek).
/// </summary>
public static class SiparisCari
{
    public sealed record DepoSatiri(int Depo, decimal Stok, decimal Acik, decimal Satis7, decimal Satis30, decimal SatisGecmis, decimal Gunluk, decimal Oneri);

    public sealed record Urun(string Kod, string Ad, string Birim, string Barkod, decimal KoliIci, decimal SonAlisFiyat, DateTime? SonAlisTarih,
                              List<DepoSatiri> Depolar);

    public sealed record SatirIstek(string Urun, decimal Miktar, decimal? BirimFiyat);
    public sealed record DepoSiparisi(int Depo, List<SatirIstek> Satirlar);
    public sealed record KoliKaydi(string StokKodu, decimal KoliIci);
    public sealed record TopluIstek(string CariKod, DateTime? TeslimTarihi, string? BelgeNo, List<DepoSiparisi> Siparisler,
                                    List<KoliKaydi>? Koliler, string? Eposta, string? Not);
    public sealed record TopluSonuc(List<Siparisler.Sonuc> Kaydedilen, List<string> Hatalar, string? EpostaGonderildi, string? EpostaHatasi);

    private sealed record Ham(string Kod, int Depo, decimal Stok, decimal Acik, decimal Satis7, decimal Satis30, decimal SatisGecmis);
    private sealed record HamUrun(string Kod, string Ad, string Birim, string Barkod, decimal Birim2Katsayi, decimal SonAlis, DateTime? SonAlisTarih);

    public static void Map(WebApplication app)
    {
        var g = app.MapGroup("/api/siparis/cari").RequireYetki(Yetkiler.Siparis).WithTags("Sipariş");

        g.MapGet("/oneri", (string cari, string depolar, int? gecmis, int? gun, bool? stokHaric, ClaimsPrincipal user, Db db) =>
        {
            var liste = DepoListesi(depolar, user);
            using var conn = db.Mikro();
            var cariKod = MikroEvrak.Cari(conn, null, cari).Kod;
            return Results.Ok(Hesapla(conn, db, cariKod, liste, Siparisler.Gecmis(gecmis), Siparisler.Gun(gun), stokHaric == true));
        });

        // Tedarikçinin kayıtlı e-postası (önce Bütçem'de en son kullanılan, yoksa Mikro cari kartı).
        g.MapGet("/iletisim", (string cari, Db db) =>
        {
            using var conn = db.Mikro();
            var bos = new Siparisler.Evrak(Siparisler.Tedarikci, "", 0, DateTime.Today, DateTime.Today, 0, "", cari.Trim(), "", "", []);
            var (eposta, _) = Siparisler.Iletisim(conn, db, bos);
            return Results.Ok(new { eposta, epostaHazir = Eposta.Hazir(app.Configuration) });
        });

        g.MapPost("/", (TopluIstek istek, ClaimsPrincipal user, Db db, MikroYazici yazici, IConfiguration config, IslemLogu log) =>
        {
            var sonuc = TopluKaydet(db, yazici, config, user, istek);
            log.Yaz(user.Id(), "siparis_toplu", new { istek, sonuc });
            return Results.Ok(sonuc);
        });
    }

    private static List<int> DepoListesi(string depolar, ClaimsPrincipal user)
    {
        var liste = depolar.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
                           .Select(x => int.TryParse(x, out var d) ? d : throw new IslemHatasi($"Depo anlaşılamadı: {x}")).Distinct().ToList();
        if (liste.Count == 0) throw new IslemHatasi("En az bir mağaza seçin.");
        foreach (var d in liste) user.DepoYetkisi(d);
        return liste;
    }

    /// <param name="stokHaric">Mikro'daki stok yanlış olabileceği için stok düşülmeden, yalnız satışa göre (açık sipariş yine düşülür).</param>
    public static List<Urun> Hesapla(IDbConnection conn, Db db, string cari, List<int> depolar, int gecmis, int gun, bool stokHaric = false)
    {
        var bugun = DateTime.Today;
        var p = new
        {
            cari, depolar,
            girisBas = bugun.AddDays(-365),
            satisBas = bugun.AddDays(-Math.Max(gecmis, 30)),
            bas7 = bugun.AddDays(-7), bas30 = bugun.AddDays(-30), basG = bugun.AddDays(-gecmis),
            yarin = bugun.AddDays(1), acikBas = bugun.AddDays(-30),
        };
        // Tedarikçinin ürünleri ve son alışları (her ürünün tüm depolardaki en son alışı).
        const string UrunCte = """
            WITH aday AS (
                SELECT DISTINCT h.sth_stok_kod AS kod FROM STOK_HAREKETLERI h WITH (NOLOCK)
                WHERE h.sth_cari_cinsi = 0 AND h.sth_cari_kodu = @cari AND h.sth_tip = 0 AND h.sth_evraktip IN (3, 13) AND h.sth_normal_iade = 0
                  AND h.sth_tarih >= @girisBas AND ISNULL(h.sth_iptal, 0) = 0
                UNION
                -- Stok kartında satıcısı bu cari olan, son bir yılda hareketi olan ürün (eski kayıtlar listeyi şişirmesin).
                SELECT st.sto_kod FROM STOKLAR st WITH (NOLOCK) WHERE st.sto_sat_cari_kod = @cari
                  AND EXISTS (SELECT 1 FROM STOK_HAREKETLERI h WITH (NOLOCK) WHERE h.sth_stok_kod = st.sto_kod AND h.sth_tarih >= @girisBas)
            ),
            urun AS (
                SELECT a.kod FROM aday a JOIN STOKLAR st WITH (NOLOCK) ON st.sto_kod = a.kod
                WHERE ISNULL(st.sto_pasif_fl, 0) = 0 AND ISNULL(st.sto_siparis_dursun, 0) = 0
            )
            """;
        var urunler = conn.Query<HamUrun>(UrunCte + """
            , son AS (
                SELECT h.sth_stok_kod AS kod, h.sth_tarih AS tarih,
                       (h.sth_tutar - h.sth_iskonto1 - h.sth_iskonto2 - h.sth_iskonto3 - h.sth_iskonto4 - h.sth_iskonto5 - h.sth_iskonto6) / h.sth_miktar AS f,
                       ROW_NUMBER() OVER (PARTITION BY h.sth_stok_kod ORDER BY h.sth_tarih DESC, h.sth_create_date DESC) AS r
                FROM STOK_HAREKETLERI h WITH (NOLOCK)
                WHERE h.sth_cari_cinsi = 0 AND h.sth_cari_kodu = @cari AND h.sth_tip = 0 AND h.sth_evraktip IN (3, 13)
                  AND h.sth_normal_iade = 0 AND h.sth_miktar > 0 AND h.sth_tarih >= @girisBas AND ISNULL(h.sth_iptal, 0) = 0
            )
            SELECT st.sto_kod AS Kod, st.sto_isim AS Ad, ISNULL(st.sto_birim1_ad, '') AS Birim,
                   ISNULL((SELECT TOP 1 b.bar_kodu FROM BARKOD_TANIMLARI b WITH (NOLOCK) WHERE b.bar_stokkodu = st.sto_kod), st.sto_kod) AS Barkod,
                   CAST(ABS(ISNULL(st.sto_birim2_katsayi, 0)) AS decimal(18,3)) AS Birim2Katsayi,
                   CAST(ISNULL(fiy.f, 0) AS decimal(18,4)) AS SonAlis, fiy.tarih AS SonAlisTarih
            FROM urun u
            JOIN STOKLAR st WITH (NOLOCK) ON st.sto_kod = u.kod
            LEFT JOIN son fiy ON fiy.kod = u.kod AND fiy.r = 1
            ORDER BY st.sto_isim
            OPTION (RECOMPILE)
            """, p, commandTimeout: 180).ToList();
        if (urunler.Count == 0) return [];

        var ham = conn.Query<Ham>(UrunCte + """
            , sat AS (
                SELECT h.sth_stok_kod AS kod, h.sth_cikis_depo_no AS depo,
                       SUM(CASE WHEN h.sth_tarih >= @bas7 THEN 1 ELSE 0 END * CASE WHEN h.sth_normal_iade = 1 THEN -1 ELSE 1 END * h.sth_miktar) AS s7,
                       SUM(CASE WHEN h.sth_tarih >= @bas30 THEN 1 ELSE 0 END * CASE WHEN h.sth_normal_iade = 1 THEN -1 ELSE 1 END * h.sth_miktar) AS s30,
                       SUM(CASE WHEN h.sth_tarih >= @basG THEN 1 ELSE 0 END * CASE WHEN h.sth_normal_iade = 1 THEN -1 ELSE 1 END * h.sth_miktar) AS sg
                FROM STOK_HAREKETLERI h WITH (NOLOCK)
                JOIN urun u ON u.kod = h.sth_stok_kod
                WHERE h.sth_tarih >= @satisBas AND h.sth_tarih < @yarin AND h.sth_tip = 1 AND h.sth_evraktip = 4
                  AND ISNULL(h.sth_iptal, 0) = 0 AND h.sth_cikis_depo_no IN @depolar
                GROUP BY h.sth_stok_kod, h.sth_cikis_depo_no
            ),
            stok AS (
                SELECT o.sho_StokKodu AS kod, o.sho_Depo AS depo, SUM(o.sho_GirisNormal + o.sho_GirisIade - o.sho_CikisNormal - o.sho_CikisIade) AS miktar
                FROM STOK_HAREKETLERI_OZET o WITH (NOLOCK) JOIN urun u ON u.kod = o.sho_StokKodu
                WHERE o.sho_Depo IN @depolar AND o.sho_HareketCins NOT IN (9, 15)
                GROUP BY o.sho_StokKodu, o.sho_Depo
            ),
            acik AS (
                SELECT kod, depo, SUM(kalan) AS miktar FROM (
                    SELECT s.sip_stok_kod AS kod, s.sip_depono AS depo, s.sip_miktar - s.sip_teslim_miktar AS kalan
                    FROM SIPARISLER s WITH (NOLOCK) JOIN urun u ON u.kod = s.sip_stok_kod
                    WHERE s.sip_tip = 1 AND s.sip_depono IN @depolar AND s.sip_kapat_fl = 0 AND ISNULL(s.sip_iptal, 0) = 0
                      AND s.sip_miktar > s.sip_teslim_miktar AND s.sip_tarih >= @acikBas
                      -- Mikro'da irsaliye siparişe bağlanmadan girilince sipariş açık kalır: siparişten sonra aynı depoya
                      -- bu ürün için alış girmişse sipariş gelmiş sayılır.
                      AND NOT EXISTS (SELECT 1 FROM STOK_HAREKETLERI g WITH (NOLOCK)
                                      WHERE g.sth_stok_kod = s.sip_stok_kod AND g.sth_tarih >= s.sip_tarih AND g.sth_tip = 0
                                        AND g.sth_evraktip IN (3, 13) AND g.sth_normal_iade = 0 AND g.sth_giris_depo_no = s.sip_depono)
                    UNION ALL
                    SELECT s.ssip_stok_kod, s.ssip_girdepo, s.ssip_miktar - s.ssip_teslim_miktar
                    FROM DEPOLAR_ARASI_SIPARISLER s WITH (NOLOCK) JOIN urun u ON u.kod = s.ssip_stok_kod
                    WHERE s.ssip_girdepo IN @depolar AND s.ssip_kapat_fl = 0 AND ISNULL(s.ssip_iptal, 0) = 0
                      AND s.ssip_miktar > s.ssip_teslim_miktar AND s.ssip_tarih >= @acikBas
                      AND NOT EXISTS (SELECT 1 FROM STOK_HAREKETLERI g WITH (NOLOCK)
                                      WHERE g.sth_stok_kod = s.ssip_stok_kod AND g.sth_tarih >= s.ssip_tarih AND g.sth_tip = 2
                                        AND g.sth_cins = 6 AND g.sth_giris_depo_no = s.ssip_girdepo)
                ) a GROUP BY kod, depo
            ),
            anahtar AS (SELECT kod, depo FROM sat UNION SELECT kod, depo FROM stok UNION SELECT kod, depo FROM acik)
            SELECT k.kod AS Kod, k.depo AS Depo, CAST(ISNULL(st.miktar, 0) AS decimal(18,3)) AS Stok, CAST(ISNULL(a.miktar, 0) AS decimal(18,3)) AS Acik,
                   CAST(ISNULL(s.s7, 0) AS decimal(18,3)) AS Satis7, CAST(ISNULL(s.s30, 0) AS decimal(18,3)) AS Satis30,
                   CAST(ISNULL(s.sg, 0) AS decimal(18,3)) AS SatisGecmis
            FROM anahtar k
            LEFT JOIN sat s ON s.kod = k.kod AND s.depo = k.depo
            LEFT JOIN stok st ON st.kod = k.kod AND st.depo = k.depo
            LEFT JOIN acik a ON a.kod = k.kod AND a.depo = k.depo
            OPTION (RECOMPILE)
            """, p, commandTimeout: 180).ToLookup(x => x.Kod);

        Dictionary<string, decimal> koli;
        using (var app = db.App())
            koli = app.Query<(string Kod, decimal Ici)>("SELECT StokKodu, KoliIci FROM UrunKoliIci").ToDictionary(x => x.Kod, x => x.Ici);

        return urunler.Select(u =>
        {
            var satirlar = depolar.Select(d =>
            {
                var h = ham[u.Kod].FirstOrDefault(x => x.Depo == d) ?? new Ham(u.Kod, d, 0, 0, 0, 0, 0);
                // Son hafta daha hızlı satıyorsa o hız esas alınır (kampanya, mevsim); yavaşladıysa uzun ortalama korunur.
                var gunluk = Math.Max(Math.Max(h.SatisGecmis, 0) / gecmis, Math.Max(h.Satis7, 0) / 7);
                var oneri = Siparisler.OnerilenMiktar(gunluk, gun, stokHaric ? 0 : h.Stok, h.Acik);
                // Rafta yok (stok 0 ya da eksi), yolda da yok ama son 30 günde satmış: en az 1 önerilir (koli içi varsa 1 koli olur).
                if (oneri == 0 && !stokHaric && h.Stok <= 0 && h.Acik <= 0 && h.Satis30 > 0) oneri = 1;
                return new DepoSatiri(d, h.Stok, h.Acik, h.Satis7, h.Satis30, h.SatisGecmis, Math.Round(gunluk, 3), oneri);
            }).ToList();
            var koliIci = koli.TryGetValue(u.Kod, out var k) ? k : u.Birim2Katsayi > 1 ? u.Birim2Katsayi : 0;
            return new Urun(u.Kod, u.Ad.Trim(), u.Birim, u.Barkod, koliIci, Math.Round(u.SonAlis, 4), u.SonAlisTarih, satirlar);
        }).ToList();
    }

    public static Siparisler.Evrak KoliEkle(Db db, Siparisler.Evrak e)
    {
        if (e.Satirlar.Count == 0) return e;
        using var conn = db.App();
        var k = conn.Query<(string Kod, decimal Ici)>("SELECT StokKodu, KoliIci FROM UrunKoliIci WHERE StokKodu IN @kodlar",
            new { kodlar = e.Satirlar.Select(s => s.StokKodu).Distinct().ToList() }).ToDictionary(x => x.Kod, x => x.Ici);
        return e with { KoliIci = k };
    }

    /// <summary>Her mağaza için ayrı Mikro siparişi; biri hata verirse diğerleri kaydedilir, hata listelenir. İstenirse tek e-posta.</summary>
    public static TopluSonuc TopluKaydet(Db db, MikroYazici yazici, IConfiguration config, ClaimsPrincipal user, TopluIstek istek)
    {
        if (string.IsNullOrWhiteSpace(istek.CariKod)) throw new IslemHatasi("Tedarikçi seçin.");
        var gidecek = (istek.Siparisler ?? []).Where(s => s.Satirlar?.Any(x => x.Miktar > 0) == true).ToList();
        if (gidecek.Count == 0) throw new IslemHatasi("Sipariş miktarı girilen ürün yok.");
        string? adres = null;
        if (!string.IsNullOrWhiteSpace(istek.Eposta))
        {
            adres = istek.Eposta.Trim();
            if (!System.Net.Mail.MailAddress.TryCreate(adres, out _)) throw new IslemHatasi("Geçerli bir e-posta adresi yazın.");
            if (!Eposta.Hazir(config)) throw new IslemHatasi("E-posta ayarları yapılmamış (appsettings.json, Eposta bölümü). Önce yalnız kaydedin.");
        }
        foreach (var s in gidecek) user.DepoYetkisi(s.Depo);

        // Koli içi bilgileri (sonraki siparişlerde hatırlansın).
        var koliler = (istek.Koliler ?? []).Where(k => k.KoliIci > 0 && k.KoliIci <= 100000 && !string.IsNullOrWhiteSpace(k.StokKodu)).ToList();
        if (koliler.Count > 0)
        {
            using var conn = db.App();
            conn.Execute("""
                MERGE UrunKoliIci AS t USING (SELECT @StokKodu AS StokKodu) AS s ON t.StokKodu = s.StokKodu
                WHEN MATCHED AND t.KoliIci <> @KoliIci THEN UPDATE SET KoliIci = @KoliIci, KullaniciId = @kid, Zaman = SYSDATETIME()
                WHEN NOT MATCHED THEN INSERT (StokKodu, KoliIci, KullaniciId) VALUES (@StokKodu, @KoliIci, @kid);
                """, koliler.Select(k => new { k.StokKodu, k.KoliIci, kid = user.Id() }));
        }

        var kaydedilen = new List<Siparisler.Sonuc>();
        var hatalar = new List<string>();
        foreach (var s in gidecek)
        {
            var e = new Siparisler.Istek(s.Depo, Siparisler.Tedarikci, istek.CariKod.Trim(), DateTime.Today, istek.TeslimTarihi, istek.BelgeNo,
                s.Satirlar.Where(x => x.Miktar > 0).Select(x => new Siparisler.SatirIstek(x.Urun, x.Miktar, x.BirimFiyat is > 0 ? x.BirimFiyat : null)).ToList());
            try
            {
                Siparisler.Dogrula(e, user);
                kaydedilen.Add(Siparisler.Kaydet(yazici, config, e));
            }
            catch (IslemHatasi ex) { hatalar.Add($"Depo {s.Depo}: {ex.Message}"); }
        }

        string? gonderildi = null, epostaHatasi = null;
        if (adres is not null && kaydedilen.Count > 0)
        {
            try
            {
                using var m = db.Mikro();
                var evraklar = kaydedilen.Select(k => KoliEkle(db, Siparisler.EvrakOku(m, k.Tur, k.Seri, k.Sira))).ToList();
                var firma = config["Firma:Ad"] ?? "Bütçem";
                var ilk = evraklar[0];
                var konu = evraklar.Count == 1
                    ? $"{firma} sipariş {ilk.Seri} {ilk.Sira} · {ilk.DepoAdi}"
                    : $"{firma} sipariş · {evraklar.Count} mağaza ({string.Join(", ", evraklar.Select(x => x.DepoAdi))})";
                var govde = (string.IsNullOrWhiteSpace(istek.Not) ? "" : istek.Not.Trim() + "\n\n")
                            + string.Join("\n\n----------\n\n", evraklar.Select(x => SiparisBelgesi.Metin(x, config)));
                Eposta.Gonder(config, adres, konu, govde, evraklar.Select(x => (SiparisBelgesi.Pdf(x, config), $"Siparis_{x.Seri}{x.Sira}.pdf")));
                foreach (var x in evraklar) Siparisler.GonderimKaydet(db, user, x, "eposta", adres);
                gonderildi = adres;
            }
            catch (IslemHatasi ex) { epostaHatasi = ex.Message; }
        }
        return new TopluSonuc(kaydedilen, hatalar, gonderildi, epostaHatasi);
    }
}
