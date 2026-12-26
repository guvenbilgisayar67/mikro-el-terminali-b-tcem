using System.Security.Claims;
using System.Text.Json;
using Butcem.Api.Infrastructure;
using Dapper;

namespace Butcem.Api.Features;

/// <summary>
/// Toptan alış irsaliyesi talebi (terminal). İki türü var:
///   planlı  : tedarikçiye verilmiş açık siparişlere (SIPARISLER, sip_tip 1) karşı mal kabul.
///   plansız : siparişe bağlı olmayan serbest irsaliye.
///   iade    : toptan alış iade irsaliyesi, tedarikçiye geri gönderilen mal (onayda Faturalar.AlisIadeIrsaliyesi, evrak tipi 1, iade).
///   satis   : toptan satış irsaliyesi, müşteriye çıkan mal (onayda Faturalar.SatisIrsaliyesi, evrak tipi 1, normal). Fiyat KDV hariç
///             saklanır; terminal KDV dahil gönderirse (kdvDahil) talep oluşurken KDV'den arındırılır.
/// Talep Mikro'ya yazılmadan ButcemApp.AlisIrsaliyeTalepleri'nde bekler. Onay yetkisi olan (merkez) miktarı ve fiyatı düzeltip
/// onaylayınca Faturalar.AlisIrsaliyesi ile Mikro'ya toptan alış irsaliyesi (STOK_HAREKETLERI, evrak tipi 13) yazılır.
///
/// Planlıda Mikro'nun kendi davranışı (gerçek veriden doğrulandı, 14.683 bağlı satır):
///   - irsaliye satırının sth_sip_uid'i sipariş satırının sip_Guid'ini gösterir,
///   - sipariş satırının sip_teslim_miktar'ı bağlı irsaliye miktarları toplamına eşittir (Mikro trigger'ı yapmaz, uygulama artırır),
///   - teslim tamamlansa da sip_kapat_fl değişmez (kapatma elle yapılır); SIPARISLER_OZET'i SIPARISLER trigger'ı günceller,
///   - siparişten fazla gelen miktar ayrı, bağsız satır olarak yazılır; siparişte olmayan ürün de aynı irsaliyede bağsız satırdır.
/// Bir ürün seçili siparişlerin birden fazla satırında varsa en eski siparişten başlayarak kalan miktarı kadar dağıtılır.
/// </summary>
public static class AlisIrsaliyeTalepleri
{
    public const string Planli = "planli", Plansiz = "plansiz", Iade = "iade", Satis = "satis", Seri = "AIT";
    private static readonly Guid Bos = Guid.Empty;

    public sealed record Siparis(string Seri, int Sira);
    public sealed record SatirIstek(string Urun, decimal Miktar, decimal? BirimFiyat, bool KdvDahil = false);
    public sealed record Istek(string? Tur, string CariKod, int DepoNo, DateTime? Tarih, string? BelgeNo, DateTime? BelgeTarih,
                               List<Siparis>? Siparisler, List<SatirIstek> Satirlar);
    public sealed record Sonuc(int Id, string Seri, int Sira, decimal Toplam);

    public sealed record Ozet(int Id, string Tur, int Depo, string DepoAdi, string CariKod, string CariAd, string BelgeNo, DateTime Tarih,
                              string Siparisler, string Durum, string Olusturan, DateTime Zaman, string? Onaylayan, DateTime? OnayZamani,
                              string? RedSebebi, string? MikroSeri, int? MikroSira, int SatirSayisi, decimal Miktar, decimal Tutar);

    public sealed record Satir(int SatirNo, string StokKodu, string UrunAdi, string Birim, decimal Miktar, decimal BirimFiyat,
                               decimal? OnayMiktar, decimal? OnayFiyat)
    {
        /// <summary>Planlı: seçili siparişlerde bu ürünün sipariş / önceden gelen / kalan miktarı (canlı, Mikro'dan).</summary>
        public decimal? SiparisMiktar { get; init; }
        public decimal? OncedenGelen { get; init; }
        public decimal? SiparisFiyat { get; init; }
    }

    public sealed record Detay(Ozet Talep, List<Satir> Satirlar)
    {
        /// <summary>Planlı: seçili siparişlerde olup bu irsaliyede hiç gelmeyen ürünler.</summary>
        public List<SiparisSatiri> Gelmeyenler { get; init; } = [];
    }

    public sealed record SiparisEvrak(string Seri, int Sira, DateTime Tarih, int Depo, int Kalem, decimal Miktar, decimal Teslim, decimal Kalan);
    public sealed record SiparisSatiri(Guid Guid, string Seri, int Sira, DateTime Tarih, string StokKodu, string UrunAdi, string Birim,
                                       string Barkod, decimal Miktar, decimal Teslim, decimal Kalan, decimal Fiyat);

    public sealed record OnaySatiri(string StokKodu, decimal Miktar, decimal BirimFiyat);
    public sealed record OnayIstek(DateTime? Tarih, string? BelgeNo, List<OnaySatiri>? Satirlar);
    public sealed record RedIstek(string? Sebep);
    public sealed record YazdirIstek(int? YaziciId);
    public sealed record A4Yazici(int Id, string Ad, DateTime? AjanSonGorulme);

    private static List<A4Yazici> A4Yazicilari(Db db, int depo)
    {
        using var conn = db.App();
        return conn.Query<A4Yazici>("""
            SELECT y.Id, y.Ad, a.SonGorulme AS AjanSonGorulme FROM Yazicilar y JOIN YazdirmaAjanlari a ON a.Id = y.AjanId
            WHERE y.Aktif = 1 AND a.Aktif = 1 AND y.Tur = 'a4' AND a.DepoNo = @depo ORDER BY y.Id
            """, new { depo }).ToList();
    }

    public static void Map(WebApplication app)
    {
        var g = app.MapGroup("/api/alis-irsaliye-talep").RequireYetki(Yetkiler.AlisIrsaliye, Yetkiler.AlisIrsaliyeOnay).WithTags("Alış irsaliyesi talebi");

        // Terminal (planlı): tedarikçinin bu depoya açık siparişleri.
        g.MapGet("/siparisler", (string cari, int depo, ClaimsPrincipal user, Db db) =>
        {
            user.DepoYetkisi(depo);
            using var conn = db.Mikro();
            return Results.Ok(conn.Query<SiparisEvrak>("""
                SELECT sip_evrakno_seri AS Seri, sip_evrakno_sira AS Sira, MIN(sip_tarih) AS Tarih, MIN(sip_depono) AS Depo, COUNT(*) AS Kalem,
                       CAST(SUM(sip_miktar) AS decimal(18,3)) AS Miktar, CAST(SUM(sip_teslim_miktar) AS decimal(18,3)) AS Teslim,
                       CAST(SUM(CASE WHEN sip_miktar > sip_teslim_miktar THEN sip_miktar - sip_teslim_miktar ELSE 0 END) AS decimal(18,3)) AS Kalan
                FROM SIPARISLER WITH (NOLOCK)
                WHERE sip_tip = 1 AND sip_musteri_kod = @cari AND sip_depono = @depo AND sip_kapat_fl = 0 AND ISNULL(sip_iptal, 0) = 0
                GROUP BY sip_evrakno_seri, sip_evrakno_sira
                HAVING SUM(CASE WHEN sip_miktar > sip_teslim_miktar THEN 1 ELSE 0 END) > 0
                ORDER BY MIN(sip_tarih) DESC, sip_evrakno_sira DESC
                """, new { cari = cari.Trim(), depo }));
        });

        // Terminal (planlı): seçili siparişlerin satırları (sipariş, gelen, kalan, fiyat). siparis=SERI|SIRA, birden fazla olabilir.
        g.MapGet("/siparis-satirlari", (string cari, int depo, string[] siparis, ClaimsPrincipal user, Db db, IConfiguration config) =>
        {
            user.DepoYetkisi(depo);
            using var conn = db.Mikro();
            return Results.Ok(SiparisSatirlari(conn, null, cari.Trim(), depo, Ayristir(siparis), false));
        });

        g.MapPost("/", (Istek istek, HttpRequest req, ClaimsPrincipal user, Db db, IConfiguration config, IslemLogu log) =>
        {
            user.DepoYetkisi(istek.DepoNo);
            // Satış irsaliyesi satış faturası yetkisiyle, diğerleri alış irsaliyesi yetkisiyle girilir.
            var gereken = istek.Tur == Satis ? Yetkiler.SatisFatura : Yetkiler.AlisIrsaliye;
            if (!user.HasClaim(Yetkiler.YetkiClaim, gereken)) return Results.Forbid();
            return TekrarKoruma.Calistir(req, db, "alis_irsaliye_talep", user.Id(), () =>
            {
                var sonuc = Olustur(db, user, istek, config);
                log.Yaz(user.Id(), "alis_irsaliye_talep", new { istek, sonuc });
                return sonuc;
            });
        }).RequireYetki(Yetkiler.AlisIrsaliye, Yetkiler.SatisFatura);

        g.MapGet("/", (string? durum, int? depo, DateTime? bas, ClaimsPrincipal user, Db db) =>
        {
            if (user.MagazaKullanicisi()) depo = user.Depo();
            using var conn = db.App();
            var liste = conn.Query<Ozet>(OzetSql + """
                WHERE (@durum IS NULL OR t.Durum = @durum) AND (@depo IS NULL OR t.Depo = @depo) AND t.Zaman >= @bas
                GROUP BY t.Id, t.Tur, t.Depo, t.CariKod, t.CariAd, t.BelgeNo, t.Tarih, t.Siparisler, t.Durum, k.AdSoyad, t.Zaman, o.AdSoyad,
                         t.OnayZamani, t.RedSebebi, t.MikroSeri, t.MikroSira
                ORDER BY CASE t.Durum WHEN 'bekliyor' THEN 0 ELSE 1 END, t.Zaman DESC
                """, new { durum = string.IsNullOrWhiteSpace(durum) ? null : durum, depo, bas = (bas ?? DateTime.Today.AddDays(-60)).Date }).ToList();
            return Results.Ok(DepoAdlari(db, liste));
        });

        g.MapGet("/{id:int}", (int id, ClaimsPrincipal user, Db db) => Results.Ok(DetayOku(db, user, id)));

        g.MapPost("/{id:int}/onayla", (int id, OnayIstek istek, ClaimsPrincipal user, Db db, MikroYazici yazici, IConfiguration config, IslemLogu log) =>
        {
            var sonuc = Onayla(db, yazici, config, user, id, istek);
            log.Yaz(user.Id(), "alis_irsaliye_onay", new { id, istek, sonuc });
            return Results.Ok(sonuc);
        }).RequireYetki(Yetkiler.AlisIrsaliyeOnay);

        // İade irsaliyesini mağazanın A4 yazıcısına (mağaza bilgisayarındaki yazdırma programı) gönderir.
        g.MapGet("/{id:int}/yazicilar", (int id, ClaimsPrincipal user, Db db) => Results.Ok(A4Yazicilari(db, DetayOku(db, user, id).Talep.Depo)));
        g.MapPost("/{id:int}/yazdir", (int id, YazdirIstek? istek, ClaimsPrincipal user, Db db, IConfiguration config, IslemLogu log) =>
        {
            var d = DetayOku(db, user, id);
            if (d.Talep.Tur != Iade) throw new IslemHatasi("Yalnız iade irsaliyesi yazdırılır.");
            if (d.Talep.Durum == "reddedildi") throw new IslemHatasi("Reddedilmiş iade yazdırılamaz.");
            var yazicilar = A4Yazicilari(db, d.Talep.Depo);
            var yazici = istek?.YaziciId is { } yid ? yazicilar.FirstOrDefault(y => y.Id == yid) : yazicilar.FirstOrDefault();
            if (yazici is null)
                throw new IslemHatasi($"{d.Talep.DepoAdi} için tanımlı A4 yazıcı yok. Yönetim › Yazıcılar'dan mağaza bilgisayarındaki yazıcıyı \"a4\" olarak ekleyin.");
            Dictionary<string, string> barkodlar;
            using (var m = db.Mikro())
                barkodlar = m.Query<(string Kod, string Barkod)>("""
                    SELECT bar_stokkodu, MIN(bar_kodu) FROM BARKOD_TANIMLARI WITH (NOLOCK) WHERE bar_stokkodu IN @kodlar GROUP BY bar_stokkodu
                    """, new { kodlar = d.Satirlar.Select(s => s.StokKodu).ToList() }).ToDictionary(x => x.Kod, x => x.Barkod);
            var sayfalar = IadeBelgesi.Sayfalar(d.Talep, IadeBelgesi.Satirlar(d, k => barkodlar.GetValueOrDefault(k, k)), config["Firma:Ad"] ?? "Bütçem");
            long isId;
            using (var app = db.App())
                isId = EtiketBaskisi.IsEkle(app, yazici.Id, "iade", sayfalar.Count, EtiketBaskisi.Zip(sayfalar), user.Id());
            log.Yaz(user.Id(), "iade_yazdir", new { id, yazici = yazici.Id, isId });
            return Results.Ok(new { isId, yazici = yazici.Ad, sayfa = sayfalar.Count });
        });

        g.MapPost("/{id:int}/reddet", (int id, RedIstek istek, ClaimsPrincipal user, Db db, IslemLogu log) =>
        {
            using var conn = db.App();
            var n = conn.Execute("""
                UPDATE AlisIrsaliyeTalepleri SET Durum = 'reddedildi', OnaylayanId = @kid, OnayZamani = SYSDATETIME(), RedSebebi = @sebep
                WHERE Id = @id AND Durum = 'bekliyor'
                """, new { id, kid = user.Id(), sebep = Kes(istek.Sebep?.Trim(), 200) });
            if (n == 0) throw new IslemHatasi("İrsaliye bekleyen durumda değil.");
            log.Yaz(user.Id(), "alis_irsaliye_red", new { id, istek });
            return Results.Ok();
        }).RequireYetki(Yetkiler.AlisIrsaliyeOnay);
    }

    private const string OzetSql = """
        SELECT t.Id, t.Tur, t.Depo, CAST('' AS nvarchar(60)) AS DepoAdi, t.CariKod, t.CariAd, ISNULL(t.BelgeNo, '') AS BelgeNo, t.Tarih,
               ISNULL(t.Siparisler, '') AS Siparisler, t.Durum, ISNULL(k.AdSoyad, '') AS Olusturan, t.Zaman, o.AdSoyad AS Onaylayan,
               t.OnayZamani, t.RedSebebi, t.MikroSeri, t.MikroSira, COUNT(s.SatirNo) AS SatirSayisi,
               CAST(ISNULL(SUM(ISNULL(s.OnayMiktar, s.Miktar)), 0) AS decimal(18,3)) AS Miktar,
               CAST(ISNULL(SUM(ROUND(ISNULL(s.OnayMiktar, s.Miktar) * ISNULL(s.OnayFiyat, s.BirimFiyat), 2)), 0) AS decimal(18,2)) AS Tutar
        FROM AlisIrsaliyeTalepleri t
        LEFT JOIN AlisIrsaliyeTalepSatirlari s ON s.TalepId = t.Id
        LEFT JOIN Kullanicilar k ON k.Id = t.OlusturanId
        LEFT JOIN Kullanicilar o ON o.Id = t.OnaylayanId

        """;

    private static string? Kes(string? s, int n) => s is null ? null : s.Length <= n ? s : s[..n];

    private static List<Siparis> Ayristir(IEnumerable<string>? s) =>
        (s ?? []).SelectMany(x => x.Split(';', StringSplitOptions.RemoveEmptyEntries)).Select(x =>
        {
            var p = x.Split('|');
            if (p.Length != 2 || !int.TryParse(p[1], out var sira)) throw new IslemHatasi($"Sipariş numarası anlaşılamadı: {x}");
            return new Siparis(p[0].Trim(), sira);
        }).Distinct().ToList();

    private static string Yaz(List<Siparis> s) => string.Join(";", s.Select(x => $"{x.Seri}|{x.Sira}"));

    /// <summary>Seçili sipariş evraklarının bu cari ve depoya ait satırları; kilitliyse yazım sırasında satırlar kilitlenir.</summary>
    private static List<SiparisSatiri> SiparisSatirlari(System.Data.IDbConnection conn, System.Data.IDbTransaction? tx, string cari, int depo,
                                                         List<Siparis> siparisler, bool kilitli)
    {
        if (siparisler.Count == 0) return [];
        var kosul = string.Join(" OR ", siparisler.Select((_, i) => $"(s.sip_evrakno_seri = @se{i} AND s.sip_evrakno_sira = @si{i})"));
        var p = new DynamicParameters(new { cari, depo });
        for (var i = 0; i < siparisler.Count; i++) { p.Add($"se{i}", siparisler[i].Seri); p.Add($"si{i}", siparisler[i].Sira); }
        return conn.Query<SiparisSatiri>($"""
            SELECT s.sip_Guid AS Guid, s.sip_evrakno_seri AS Seri, s.sip_evrakno_sira AS Sira, s.sip_tarih AS Tarih, s.sip_stok_kod AS StokKodu,
                   ISNULL(st.sto_isim, '') AS UrunAdi, ISNULL(st.sto_birim1_ad, '') AS Birim,
                   ISNULL((SELECT TOP 1 b.bar_kodu FROM BARKOD_TANIMLARI b WITH (NOLOCK) WHERE b.bar_stokkodu = s.sip_stok_kod), s.sip_stok_kod) AS Barkod,
                   CAST(s.sip_miktar AS decimal(18,3)) AS Miktar, CAST(s.sip_teslim_miktar AS decimal(18,3)) AS Teslim,
                   CAST(CASE WHEN s.sip_miktar > s.sip_teslim_miktar AND s.sip_kapat_fl = 0 THEN s.sip_miktar - s.sip_teslim_miktar ELSE 0 END AS decimal(18,3)) AS Kalan,
                   CAST(s.sip_b_fiyat AS decimal(18,4)) AS Fiyat
            FROM SIPARISLER s {(kilitli ? "WITH (UPDLOCK, ROWLOCK)" : "WITH (NOLOCK)")}
            LEFT JOIN STOKLAR st WITH (NOLOCK) ON st.sto_kod = s.sip_stok_kod
            WHERE s.sip_tip = 1 AND s.sip_musteri_kod = @cari AND s.sip_depono = @depo AND ISNULL(s.sip_iptal, 0) = 0 AND ({kosul})
            ORDER BY s.sip_tarih, s.sip_evrakno_sira, s.sip_satirno
            """, p, tx).ToList();
    }

    public static Sonuc Olustur(Db db, ClaimsPrincipal user, Istek istek, IConfiguration? config = null)
    {
        var tur = istek.Tur switch { Planli => Planli, Iade => Iade, Satis => Satis, _ => Plansiz };
        if (string.IsNullOrWhiteSpace(istek.CariKod)) throw new IslemHatasi(tur == Satis ? "Müşteri seçin." : "Tedarikçi seçin.");
        if (istek.Satirlar is not { Count: > 0 }) throw new IslemHatasi("En az bir ürün ekleyin.");
        if (istek.Satirlar.Count > 500) throw new IslemHatasi("Bir irsaliyede en fazla 500 satır olabilir.");
        if (istek.Satirlar.Any(s => s.Miktar <= 0 || s.Miktar > 1_000_000)) throw new IslemHatasi("Miktar sıfırdan büyük olmalı.");
        if (istek.Satirlar.Any(s => s.BirimFiyat < 0)) throw new IslemHatasi("Fiyat negatif olamaz.");
        var tarih = (istek.Tarih ?? DateTime.Today).Date;
        if (tarih > DateTime.Today) throw new IslemHatasi("İleri tarihli irsaliye girilemez.");
        var siparisler = istek.Siparisler?.Distinct().ToList() ?? [];
        if (tur == Planli && siparisler.Count == 0) throw new IslemHatasi("Planlı irsaliye için en az bir sipariş seçin.");
        var cariKod = istek.CariKod.Trim();

        string cariAd;
        var satirlar = new List<(MikroEvrak.StokBilgi Stok, decimal Miktar, decimal Fiyat)>();
        using (var m = db.Mikro())
        {
            cariAd = m.ExecuteScalar<string?>("SELECT cari_unvan1 FROM CARI_HESAPLAR WITH (NOLOCK) WHERE cari_kod = @kod", new { kod = cariKod })?.Trim()
                     ?? throw new IslemHatasi($"Cari bulunamadı: {cariKod}");
            var sip = SiparisSatirlari(m, null, cariKod, istek.DepoNo, siparisler, false);
            if (tur == Planli && sip.Count == 0) throw new IslemHatasi("Seçilen siparişler bu tedarikçi ve depoda bulunamadı.");
            // Aynı ürün birden fazla okutulduysa tek satırda toplanır.
            foreach (var grup in istek.Satirlar.GroupBy(s => MikroEvrak.Stok(m, null, s.Urun).Kod))
            {
                var stok = MikroEvrak.Stok(m, null, grup.Key);
                if (tur == Satis)
                {
                    var g = grup.FirstOrDefault(s => s.BirimFiyat is > 0)
                            ?? throw new IslemHatasi($"{stok.Ad.Trim()}: satış fiyatı yok, fiyat yazın.");
                    var sf = g.BirimFiyat!.Value;
                    if (g.KdvDahil) sf /= 1 + Faturalar.KdvOrani(config!, stok.VergiPntr) / 100;
                    satirlar.Add((stok, grup.Sum(s => s.Miktar), Math.Round(sf, 4)));
                    continue;
                }
                var fiyat = grup.Select(s => s.BirimFiyat).FirstOrDefault(f => f is > 0)
                            ?? sip.FirstOrDefault(s => s.StokKodu == stok.Kod && s.Fiyat > 0)?.Fiyat
                            ?? MikroEvrak.SonAlisFiyati(m, null, stok.Kod, tarih);
                satirlar.Add((stok, grup.Sum(s => s.Miktar), Math.Round(fiyat, 4)));
            }
        }

        using var conn = db.App();
        using var tx = conn.BeginTransaction();
        var id = conn.ExecuteScalar<int>("""
            INSERT INTO AlisIrsaliyeTalepleri (Tur, Depo, CariKod, CariAd, BelgeNo, BelgeTarih, Tarih, Siparisler, OlusturanId)
            OUTPUT INSERTED.Id VALUES (@tur, @Depo, @cariKod, @cariAd, @belgeNo, @belgeTarih, @tarih, @sip, @kid)
            """, new { tur, Depo = istek.DepoNo, cariKod, cariAd = Kes(cariAd, 127), belgeNo = Kes(istek.BelgeNo?.Trim(), 50),
                       belgeTarih = (istek.BelgeTarih ?? tarih).Date, tarih, sip = Kes(Yaz(siparisler), 400), kid = user.Id() }, tx);
        conn.Execute("""
            INSERT INTO AlisIrsaliyeTalepSatirlari (TalepId, SatirNo, StokKodu, UrunAdi, Birim, Miktar, BirimFiyat)
            VALUES (@id, @SatirNo, @StokKodu, @UrunAdi, @Birim, @Miktar, @Fiyat)
            """, satirlar.Select((s, i) => new { id, SatirNo = i, StokKodu = s.Stok.Kod, UrunAdi = Kes(s.Stok.Ad.Trim(), 127),
                                                  Birim = s.Stok.Birim ?? "", s.Miktar, s.Fiyat }), tx);
        tx.Commit();
        return new Sonuc(id, Seri, id, satirlar.Sum(s => Math.Round(s.Miktar * s.Fiyat, 2)));
    }

    private static List<Ozet> DepoAdlari(Db db, List<Ozet> liste)
    {
        if (liste.Count == 0) return liste;
        using var m = db.Mikro();
        var adlar = m.Query<(int No, string Ad)>("SELECT dep_no, dep_adi FROM DEPOLAR WITH (NOLOCK)").ToDictionary(x => x.No, x => x.Ad?.Trim() ?? "");
        return liste.Select(o => o with { DepoAdi = adlar.GetValueOrDefault(o.Depo, "") }).ToList();
    }

    public static Detay DetayOku(Db db, ClaimsPrincipal user, int id)
    {
        Ozet t;
        List<Satir> satirlar;
        using (var conn = db.App())
        {
            t = conn.QuerySingleOrDefault<Ozet>(OzetSql + """
                WHERE t.Id = @id
                GROUP BY t.Id, t.Tur, t.Depo, t.CariKod, t.CariAd, t.BelgeNo, t.Tarih, t.Siparisler, t.Durum, k.AdSoyad, t.Zaman, o.AdSoyad,
                         t.OnayZamani, t.RedSebebi, t.MikroSeri, t.MikroSira
                """, new { id }) ?? throw new IslemHatasi("İrsaliye talebi bulunamadı.");
            satirlar = conn.Query<Satir>("""
                SELECT SatirNo, StokKodu, UrunAdi, Birim, Miktar, BirimFiyat, OnayMiktar, OnayFiyat
                FROM AlisIrsaliyeTalepSatirlari WHERE TalepId = @id ORDER BY SatirNo
                """, new { id }).ToList();
        }
        user.DepoYetkisi(t.Depo);
        t = DepoAdlari(db, [t])[0];
        if (t.Tur != Planli) return new Detay(t, satirlar);
        using var m = db.Mikro();
        var sip = SiparisSatirlari(m, null, t.CariKod, t.Depo, Ayristir([t.Siparisler]), false);
        var gelen = satirlar.Select(s => s.StokKodu).ToHashSet();
        // Onaylanmış talepte teslim miktarı bu irsaliyeyi de içerir; "önceden gelen" bu yüzden yalnız bekleyen talepte anlamlıdır.
        var tamam = t.Durum == "onaylandi";
        return new Detay(t, satirlar.Select(s =>
        {
            var x = sip.Where(p => p.StokKodu == s.StokKodu).ToList();
            if (x.Count == 0) return s;
            return s with
            {
                SiparisMiktar = x.Sum(p => p.Miktar),
                OncedenGelen = tamam ? null : x.Sum(p => p.Teslim),
                SiparisFiyat = x.FirstOrDefault(p => p.Fiyat > 0)?.Fiyat,
            };
        }).ToList())
        {
            Gelmeyenler = tamam ? [] : sip.Where(p => !gelen.Contains(p.StokKodu) && p.Kalan > 0).ToList(),
        };
    }

    /// <summary>
    /// Talep 'yaziliyor' ile kilitlenir, Mikro'ya tek işlemde irsaliye yazılır ve sipariş teslim miktarları artırılır, sonra 'onaylandi'.
    /// Mikro yazımı hata verirse talep yeniden 'bekliyor' olur.
    /// </summary>
    public static Faturalar.IrsaliyeSonuc Onayla(Db db, MikroYazici yazici, IConfiguration config, ClaimsPrincipal user, int id, OnayIstek istek)
    {
        var d = DetayOku(db, user, id);
        var t = d.Talep;
        if (t.Durum != "bekliyor")
            throw new IslemHatasi("Bu irsaliye zaten " + (t.Durum == "onaylandi" ? "onaylanmış." : t.Durum == "reddedildi" ? "reddedilmiş." : "işleniyor."));
        var tarih = (istek.Tarih ?? t.Tarih).Date;
        if (tarih > DateTime.Today) throw new IslemHatasi("İleri tarihli irsaliye girilemez.");

        // Merkezin düzeltmeleri: miktar 0 olan satır çıkarılır.
        var duzelt = (istek.Satirlar ?? []).ToDictionary(s => s.StokKodu, s => s);
        var son = d.Satirlar.Select(s => duzelt.TryGetValue(s.StokKodu, out var x)
            ? s with { OnayMiktar = x.Miktar, OnayFiyat = x.BirimFiyat } : s with { OnayMiktar = s.Miktar, OnayFiyat = s.BirimFiyat }).ToList();
        if (son.Any(s => s.OnayMiktar < 0 || s.OnayFiyat < 0)) throw new IslemHatasi("Miktar ve fiyat negatif olamaz.");
        var yazilacak = son.Where(s => s.OnayMiktar > 0).ToList();
        if (yazilacak.Count == 0) throw new IslemHatasi("Yazılacak satır kalmadı; irsaliyeyi reddedin.");

        using (var conn = db.App())
            if (conn.Execute("UPDATE AlisIrsaliyeTalepleri SET Durum = 'yaziliyor' WHERE Id = @id AND Durum = 'bekliyor'", new { id }) == 0)
                throw new IslemHatasi("Bu irsaliye başka biri tarafından işleniyor.");
        Faturalar.IrsaliyeSonuc sonuc;
        try
        {
            var siparisler = Ayristir([t.Siparisler]);
            var belge = string.IsNullOrWhiteSpace(istek.BelgeNo) ? t.BelgeNo : istek.BelgeNo.Trim();
            if (t.Tur == Satis)
                sonuc = Faturalar.SatisIrsaliyesi(yazici, config, new Faturalar.IrsaliyeIstek(t.CariKod, t.Depo, tarih, belge, null,
                    yazilacak.Select(s => new Faturalar.SatirIstek(s.StokKodu, s.OnayMiktar!.Value, s.OnayFiyat!.Value, null)).ToList()));
            else if (t.Tur == Iade)
                sonuc = Faturalar.AlisIadeIrsaliyesi(yazici, config, new Faturalar.IrsaliyeIstek(t.CariKod, t.Depo, tarih, belge, null,
                    yazilacak.Select(s => new Faturalar.SatirIstek(s.StokKodu, s.OnayMiktar!.Value, s.OnayFiyat!.Value, null)).ToList()));
            else
            sonuc = Faturalar.AlisIrsaliyesi(yazici, config, new Faturalar.IrsaliyeIstek(t.CariKod, t.Depo, tarih,
                string.IsNullOrWhiteSpace(istek.BelgeNo) ? t.BelgeNo : istek.BelgeNo.Trim(), null, []),
                (conn, tx) =>
                {
                    // Sipariş satırları yazım işleminin içinde kilitlenerek okunur; kalan miktar en eski siparişten dağıtılır.
                    var sip = t.Tur == Planli ? SiparisSatirlari(conn, tx, t.CariKod, t.Depo, siparisler, true) : [];
                    var liste = new List<Faturalar.SatirIstek>();
                    foreach (var s in yazilacak)
                    {
                        var kalan = s.OnayMiktar!.Value;
                        foreach (var p in sip.Where(p => p.StokKodu == s.StokKodu && p.Kalan > 0))
                        {
                            if (kalan <= 0) break;
                            var m = Math.Min(kalan, p.Kalan);
                            liste.Add(new Faturalar.SatirIstek(s.StokKodu, m, s.OnayFiyat!.Value, null, SipUid: p.Guid));
                            kalan -= m;
                        }
                        if (kalan > 0) liste.Add(new Faturalar.SatirIstek(s.StokKodu, kalan, s.OnayFiyat!.Value, null));
                    }
                    return liste;
                });
        }
        catch
        {
            using var conn = db.App();
            conn.Execute("UPDATE AlisIrsaliyeTalepleri SET Durum = 'bekliyor' WHERE Id = @id AND Durum = 'yaziliyor'", new { id });
            throw;
        }
        using (var conn = db.App())
        {
            using var tx = conn.BeginTransaction();
            conn.Execute("""
                UPDATE AlisIrsaliyeTalepSatirlari SET OnayMiktar = @OnayMiktar, OnayFiyat = @OnayFiyat WHERE TalepId = @id AND StokKodu = @StokKodu
                """, son.Select(s => new { id, s.OnayMiktar, s.OnayFiyat, s.StokKodu }), tx);
            conn.Execute("""
                UPDATE AlisIrsaliyeTalepleri SET Durum = 'onaylandi', OnaylayanId = @kid, OnayZamani = SYSDATETIME(), Tarih = @tarih,
                       MikroSeri = @Seri, MikroSira = @Sira
                WHERE Id = @id
                """, new { id, kid = user.Id(), tarih, sonuc.Seri, sonuc.Sira }, tx);
            tx.Commit();
        }
        return sonuc;
    }
}
