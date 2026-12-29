using System.Data;
using System.Security.Claims;
using Butcem.Api.Infrastructure;
using Dapper;

namespace Butcem.Api.Features;

/// <summary>
/// Alış irsaliyesi, irsaliyeden alış faturası ve satış faturası. Doğrudan alış faturası ve alış faturaları
/// listesi AlisFaturalari.cs'de.
///
/// Firmanın alış akışı (örnek: SOLAK 3973, belge 495623241): mal gelince alış irsaliyesi girilir
/// (STOK_HAREKETLERI, evrak tipi 13); fatura gelince irsaliye faturalaştırılır: tek bir
/// CARI_HESAP_HAREKETLERI satırı (evrak tipi 0, boş seri) açılır ve irsaliye satırlarının sth_fat_uid'i
/// bu satıra bağlanır. Bir irsaliye bir faturaya gider.
///
/// Satış faturası (örnek: 250142, 120.381): stok satırları (evrak tipi 4) ve cari satırı (evrak tipi 63)
/// aynı sıra numarasıyla yazılır; satırların sth_fat_uid'i cari satırını gösterir. İstenirse Mikro'nun
/// açtığı E_FATURA_ISLEMLERI kaydı da açılır, fatura Mikro'nun e-fatura/e-arşiv ekranından gönderilir.
/// </summary>
public static partial class Faturalar
{
    /// <param name="KdvDahil">true ise BirimFiyat KDV dahildir; satırın KDV oranıyla hariç fiyata çevrilir.</param>
    /// <summary>Iskontolar: en fazla 5 yüzde, Mikro'daki gibi zincirleme (her biri bir öncekinden kalan tutara uygulanır).
    /// Eski istemciler için tek IskontoYuzde de kabul edilir.</summary>
    /// <param name="SipUid">Alış irsaliyesinde satırın bağlandığı sipariş satırı (SIPARISLER.sip_Guid); yalnız sunucu içinden verilir.</param>
    public sealed record SatirIstek(string Urun, decimal Miktar, decimal BirimFiyat, decimal? IskontoYuzde, bool KdvDahil = false,
                                    List<decimal>? Iskontolar = null, [property: System.Text.Json.Serialization.JsonIgnore] Guid? SipUid = null)
    {
        public decimal[] Yuzdeler => Iskontolar is { Count: > 0 } ? [.. Iskontolar] : IskontoYuzde is { } y ? [y] : [];
    }

    public sealed record IrsaliyeIstek(string CariKod, int DepoNo, DateTime? Tarih, string? BelgeNo, DateTime? BelgeTarih,
                                       List<SatirIstek> Satirlar);

    public sealed record IrsaliyeSonuc(string Seri, int Sira, int SatirSayisi, decimal AraToplam, decimal Kdv, decimal Toplam);

    public sealed record FaturalastirIstek(string? Seri, int Sira, string? BelgeNo, DateTime? Tarih);

    public sealed record FaturaSonuc(int EvrakTip, string Seri, int Sira, decimal AraToplam, decimal Iskonto, decimal Kdv, decimal Toplam);

    public sealed record SatisIstek(string CariKod, int DepoNo, DateTime? Tarih, string? BelgeNo, List<SatirIstek> Satirlar);

    public sealed record BekleyenIrsaliye(string Seri, int Sira, DateTime Tarih, string BelgeNo, string CariKod, string CariAdi,
                                          int DepoNo, int SatirSayisi, decimal AraToplam);

    private sealed record IrsaliyeSatiri(Guid Guid, DateTime Tarih, DateTime BelgeTarih, string BelgeNo, string CariKod,
                                         string Srm, int VergiPntr, double Tutar, double Isk1, double Isk2, double Isk3,
                                         double Isk4, double Isk5, double Isk6, double Vergi, Guid FatUid);

    /// <summary>Hesaplanmış satır: tutar KDV hariç brüt, iskonto ayrı, KDV iskontodan sonra.</summary>
    private sealed record Hesap(MikroEvrak.StokBilgi Stok, decimal Miktar, decimal Tutar, decimal[] Iskontolar, double Kdv)
    {
        public decimal Iskonto => Iskontolar.Sum();
        public double Isk(int i) => i < Iskontolar.Length ? (double)Iskontolar[i] : 0;
    }

    public static void Map(WebApplication app)
    {
        var g = app.MapGroup("/api/fatura").RequireYetki(Yetkiler.AlisFatura, Yetkiler.AlisIrsaliye, Yetkiler.SatisFatura).WithTags("Fatura");

        g.MapPost("/alis-irsaliyesi", (IrsaliyeIstek istek, HttpRequest req, Db db, ClaimsPrincipal user, MikroYazici yazici, IConfiguration config, IslemLogu log) =>
        {
            user.DepoYetkisi(istek.DepoNo);
            SatirKontrol(istek.Satirlar, istek.Tarih);
            // Terminal çevrimdışı kaydedip sonra gönderebilir: aynı istemci kimliğiyle ikinci kez yazılmaz.
            return TekrarKoruma.Calistir(req, db, "alis_irsaliyesi", user.Id(), () =>
            {
                var sonuc = AlisIrsaliyesi(yazici, config, istek);
                log.Yaz(user.Id(), "alis_irsaliyesi", new { istek, sonuc });
                return sonuc;
            });
        }).RequireYetki(Yetkiler.AlisFatura);

        // Faturası henüz girilmemiş alış irsaliyeleri.
        g.MapGet("/bekleyen-irsaliyeler", (string? cari, ClaimsPrincipal user, Db db) =>
        {
            using var conn = db.Mikro();
            return Results.Ok(conn.Query<BekleyenIrsaliye>("""
                SELECT h.sth_evrakno_seri AS Seri, h.sth_evrakno_sira AS Sira, MIN(h.sth_tarih) AS Tarih,
                       MIN(h.sth_belge_no) AS BelgeNo, h.sth_cari_kodu AS CariKod, MIN(ISNULL(c.cari_unvan1, '')) AS CariAdi,
                       MIN(h.sth_giris_depo_no) AS DepoNo, COUNT(*) AS SatirSayisi, CAST(SUM(h.sth_tutar) AS decimal(18,2)) AS AraToplam
                FROM STOK_HAREKETLERI h WITH (NOLOCK)
                LEFT JOIN CARI_HESAPLAR c WITH (NOLOCK) ON c.cari_kod = h.sth_cari_kodu
                WHERE h.sth_evraktip = 13 AND h.sth_tip = 0 AND h.sth_normal_iade = 0
                  AND h.sth_fat_uid = '00000000-0000-0000-0000-000000000000'
                  AND h.sth_tarih >= DATEADD(month, -6, GETDATE())
                  AND (@cari IS NULL OR h.sth_cari_kodu = @cari)
                  AND (@depo IS NULL OR h.sth_giris_depo_no = @depo)
                GROUP BY h.sth_evrakno_seri, h.sth_evrakno_sira, h.sth_cari_kodu
                ORDER BY MIN(h.sth_tarih) DESC
                """, new { cari = string.IsNullOrWhiteSpace(cari) ? null : cari.Trim(), depo = user.MagazaKullanicisi() ? user.Depo() : null }));
        }).RequireYetki(Yetkiler.AlisFatura);

        g.MapPost("/alis/irsaliyeden", (FaturalastirIstek istek, HttpRequest req, ClaimsPrincipal user, Db db, MikroYazici yazici, IConfiguration config, IslemLogu log) =>
        {
            if (Cihazlar.TerminalMi(req)) throw new IslemHatasi("Alış faturası el terminalinden kesilemez; terminal yalnız alış irsaliyesi girer, fatura merkez panelden kesilir.");
            if (user.MagazaKullanicisi())
            {
                using var conn = db.Mikro();
                var depo = conn.ExecuteScalar<int?>("""
                    SELECT TOP 1 sth_giris_depo_no FROM STOK_HAREKETLERI WITH (NOLOCK)
                    WHERE sth_evraktip = 13 AND sth_evrakno_seri = @seri AND sth_evrakno_sira = @Sira
                    """, new { seri = istek.Seri ?? "", istek.Sira });
                if (depo is not null) user.DepoYetkisi(depo.Value);
            }
            var sonuc = Faturalastir(yazici, config, istek);
            log.Yaz(user.Id(), "alis_faturasi", new { istek, sonuc });
            return Results.Ok(sonuc);
        }).RequireYetki(Yetkiler.AlisFatura);

        MapAlis(g);

        g.MapPost("/satis", (SatisIstek istek, HttpRequest req, Db db, ClaimsPrincipal user, MikroYazici yazici, IConfiguration config, IslemLogu log) =>
        {
            user.DepoYetkisi(istek.DepoNo);
            SatirKontrol(istek.Satirlar, istek.Tarih);
            return TekrarKoruma.Calistir(req, db, "satis_faturasi", user.Id(), () =>
            {
                var sonuc = Satis(yazici, config, istek);
                log.Yaz(user.Id(), "satis_faturasi", new { istek, sonuc });
                return sonuc;
            });
        }).RequireYetki(Yetkiler.SatisFatura);

        // Toptan satış irsaliyesi: satış faturası gibi onaysız, doğrudan Mikro'ya (çıkış irsaliyesi, depo serisi).
        g.MapPost("/satis-irsaliye", (IrsaliyeIstek istek, HttpRequest req, Db db, ClaimsPrincipal user, MikroYazici yazici, IConfiguration config, IslemLogu log) =>
        {
            user.DepoYetkisi(istek.DepoNo);
            SatirKontrol(istek.Satirlar, istek.Tarih);
            return TekrarKoruma.Calistir(req, db, "satis_irsaliyesi", user.Id(), () =>
            {
                var sonuc = SatisIrsaliyesi(yazici, config, istek);
                log.Yaz(user.Id(), "satis_irsaliyesi", new { istek, sonuc });
                return sonuc;
            });
        }).RequireYetki(Yetkiler.SatisFatura);
    }

    private static void SatirKontrol(List<SatirIstek>? satirlar, DateTime? tarih)
    {
        if (satirlar is not { Count: > 0 }) throw new IslemHatasi("En az bir ürün ekleyin.");
        if (satirlar.Count > 500) throw new IslemHatasi("Bir evrakta en fazla 500 satır olabilir.");
        if (satirlar.Any(s => s.Miktar <= 0)) throw new IslemHatasi("Miktar sıfırdan büyük olmalı.");
        if (satirlar.Any(s => s.BirimFiyat < 0)) throw new IslemHatasi("Fiyat negatif olamaz.");
        if (satirlar.Any(s => s.Yuzdeler.Length > 5)) throw new IslemHatasi("Bir satırda en fazla 5 iskonto olabilir.");
        if (satirlar.Any(s => s.Yuzdeler.Any(y => y is < 0 or >= 100))) throw new IslemHatasi("İskonto %0 ile %100 arasında olmalı.");
        if (tarih is { } t && t.Date > DateTime.Today) throw new IslemHatasi("İleri tarihli evrak girilemez.");
    }

    /// <summary>KDV oranı (%) vergi göstergesine göre. Mikro'nun parametre tablosu kopyada yok; değerler hareketlerden doğrulandı.</summary>
    internal static decimal KdvOrani(IConfiguration config, int pntr)
    {
        if (config[$"Yazma:KdvOranlari:{pntr}"] is { } s) return decimal.Parse(s, System.Globalization.CultureInfo.InvariantCulture);
        return pntr switch
        {
            0 or 1 or 8 => 0m, 2 => 1m, 3 => 8m, 4 => 18m, 6 => 10m, 7 => 20m,
            _ => throw new IslemHatasi($"KDV göstergesi {pntr} için oran tanımlı değil (Yazma:KdvOranlari)."),
        };
    }

    private static List<Hesap> Hesapla(IDbConnection conn, IDbTransaction tx, IConfiguration config, List<SatirIstek> satirlar) =>
        satirlar.Select(s =>
        {
            var stok = MikroEvrak.Stok(conn, tx, s.Urun);
            var oran = KdvOrani(config, stok.VergiPntr);
            var birim = s.KdvDahil ? s.BirimFiyat / (1 + oran / 100) : s.BirimFiyat;
            var tutar = Math.Round(birim * s.Miktar, 2, MidpointRounding.AwayFromZero);
            // Mikro iskontoları yuvarlamadan ve zincirleme saklar: 901,44 için %15 + %2 + %6 =
            // 135,216 + 15,32448 + 45,0539712 (sth_isk_mas = 1, her biri kalan tutardan).
            var kalan = tutar;
            var isk = s.Yuzdeler.Select(y => { var i = Math.Round(kalan * y / 100, 10); kalan -= i; return i; }).ToArray();
            // Mikro KDV'yi satırda yuvarlamadan saklar (örn. 7,058455488).
            var kdv = (double)Math.Round(kalan * oran / 100, 10);
            return new Hesap(stok, s.Miktar, tutar, isk, kdv);
        }).ToList();

    public static IrsaliyeSonuc AlisIrsaliyesi(MikroYazici yazici, IConfiguration config, IrsaliyeIstek istek) =>
        AlisIrsaliyesi(yazici, config, istek, null);

    /// <param name="satirUret">Verilirse satırlar yazım işleminin içinde üretilir (siparişe bağlı mal kabulde sipariş satırları kilitlenerek okunur).</param>
    /// <remarks>
    /// Siparişe bağlı satırda (SipUid) Mikro'nun yaptığı gibi sth_sip_uid doldurulur ve sipariş satırının sip_teslim_miktar'ı artırılır
    /// (gerçek veride teslim miktarı = bağlı irsaliye miktarları toplamı; sip_kapat_fl değişmez, SIPARISLER_OZET'i trigger günceller).
    /// </remarks>
    public static IrsaliyeSonuc AlisIrsaliyesi(MikroYazici yazici, IConfiguration config, IrsaliyeIstek istek,
                                               Func<IDbConnection, IDbTransaction, List<SatirIstek>>? satirUret) =>
        AlisIrsaliyesiYaz(yazici, config, istek, satirUret, false);

    /// <summary>
    /// Toptan alış iade irsaliyesi: tedarikçiye mal geri gönderilir. Gerçek veride (TEPE 2602, SOLAK 735/736): STOK_HAREKETLERI
    /// sth_tip 1 (çıkış), sth_cins 0, sth_evraktip 1 (çıkış irsaliyesi), sth_normal_iade 1, depo serisi; sıra numarası aynı serideki
    /// satış irsaliyeleriyle ortaktır. Faturası (alış iade faturası) Mikro'da merkezde kesilir.
    /// </summary>
    public static IrsaliyeSonuc AlisIadeIrsaliyesi(MikroYazici yazici, IConfiguration config, IrsaliyeIstek istek) =>
        AlisIrsaliyesiYaz(yazici, config, istek, null, true);

    /// <summary>
    /// Toptan satış irsaliyesi: müşteriye mal çıkışı. Gerçek veride (TEPE 2586) iade irsaliyesiyle sütun sütun aynıdır, tek fark
    /// sth_normal_iade 0: STOK_HAREKETLERI sth_tip 1 (çıkış), sth_cins 0, sth_evraktip 1, depo serisi, ortak sıra. Faturası merkezde kesilir.
    /// </summary>
    public static IrsaliyeSonuc SatisIrsaliyesi(MikroYazici yazici, IConfiguration config, IrsaliyeIstek istek) =>
        AlisIrsaliyesiYaz(yazici, config, istek, null, true, normalIade: false);

    private static IrsaliyeSonuc AlisIrsaliyesiYaz(MikroYazici yazici, IConfiguration config, IrsaliyeIstek istek,
                                                  Func<IDbConnection, IDbTransaction, List<SatirIstek>>? satirUret, bool iade,
                                                  bool normalIade = true) => yazici.Calistir((conn, tx) =>
    {
        // iade = çıkış irsaliyesi (evrak tipi 1); normalIade = false ise satış irsaliyesi olarak yazılır.
        var evrakTip = iade ? Mikro.StokEvrakTip.CikisIrsaliyesi : Mikro.StokEvrakTip.GirisIrsaliyesi;
        var tarih = (istek.Tarih ?? DateTime.Today).Date;
        MikroEvrak.DepoKontrol(conn, tx, istek.DepoNo, tarih);
        var cari = MikroEvrak.Cari(conn, tx, istek.CariKod);
        var seri = yazici.DepoSerisi(istek.DepoNo);
        var sira = yazici.SonrakiSira(conn, tx, "STOK_HAREKETLERI", "sth_evraktip", evrakTip,
                                      "sth_evrakno_seri", seri, "sth_evrakno_sira");
        var altKur = yazici.AlternatifKur(conn, tx);
        var srm = MikroEvrak.DepoSorumlulukMerkezi(conn, tx, istek.DepoNo);
        var istekSatirlari = satirUret?.Invoke(conn, tx) ?? istek.Satirlar;
        if (istekSatirlari.Count == 0) throw new IslemHatasi("Yazılacak satır yok.");
        var satirlar = Hesapla(conn, tx, config, istekSatirlari);
        var simdi = MikroEvrak.Simdi();

        for (var i = 0; i < satirlar.Count; i++)
        {
            var s = satirlar[i];
            var net = (double)(s.Tutar - s.Iskonto);
            var d = StokSatiri(yazici, evrakTip, seri, sira, i, tarih, istek.BelgeTarih ?? tarih,
                               istek.BelgeNo, cari, s, altKur, istek.DepoNo);
            d["sth_tip"] = (byte)(iade ? Mikro.StokHarTip.Cikis : Mikro.StokHarTip.Giris);
            if (iade && normalIade) d["sth_normal_iade"] = (byte)1;
            d["sth_cari_srm_merkezi"] = srm;
            d["sth_stok_srm_merkezi"] = srm;
            d["sth_maliyet_ana"] = net;
            d["sth_maliyet_alternatif"] = Math.Round(net / altKur, 12);
            d["sth_maliyet_orjinal"] = net;
            for (var k = 1; k <= 10; k++) d[$"sth_isk_mas{k}"] = (byte)1;
            if (!iade && istekSatirlari[i].SipUid is { } sipUid)
            {
                d["sth_sip_uid"] = sipUid;
                // SIPARISLER trigger'ı SIPARISLER_OZET'e de yazdığı için etkilenen satır sayısı @@ROWCOUNT ile alınır.
                var n = conn.ExecuteScalar<int>("""
                    UPDATE SIPARISLER SET sip_teslim_miktar = sip_teslim_miktar + @miktar, sip_lastup_user = @kullanici, sip_lastup_date = @simdi
                    WHERE sip_Guid = @sipUid AND sip_tip = 1 AND sip_stok_kod = @kod AND sip_musteri_kod = @cari AND sip_depono = @depo;
                    SELECT @@ROWCOUNT;
                    """, new { miktar = (double)s.Miktar, kullanici = yazici.KullaniciNo, simdi, sipUid, kod = s.Stok.Kod, cari = cari.Kod, depo = istek.DepoNo }, tx);
                if (n != 1) throw new IslemHatasi($"{s.Stok.Ad}: bağlanacak sipariş satırı bulunamadı.");
            }
            yazici.Ekle(conn, tx, "STOK_HAREKETLERI", d);
        }
        var ara = satirlar.Sum(s => s.Tutar - s.Iskonto);
        var kdv = (decimal)satirlar.Sum(s => s.Kdv);
        return new IrsaliyeSonuc(seri, sira, satirlar.Count, ara, Math.Round(kdv, 2), Math.Round(ara + kdv, 2));
    });

    public static FaturaSonuc Faturalastir(MikroYazici yazici, IConfiguration config, FaturalastirIstek istek) => yazici.Calistir((conn, tx) =>
    {
        var seri = istek.Seri ?? "";
        var satirlar = conn.Query<IrsaliyeSatiri>("""
            SELECT sth_Guid AS Guid, sth_tarih AS Tarih, sth_belge_tarih AS BelgeTarih, sth_belge_no AS BelgeNo,
                   sth_cari_kodu AS CariKod, sth_cari_srm_merkezi AS Srm, CAST(sth_vergi_pntr AS int) AS VergiPntr,
                   sth_tutar AS Tutar, sth_iskonto1 AS Isk1, sth_iskonto2 AS Isk2, sth_iskonto3 AS Isk3,
                   sth_iskonto4 AS Isk4, sth_iskonto5 AS Isk5, sth_iskonto6 AS Isk6, sth_vergi AS Vergi, sth_fat_uid AS FatUid
            FROM STOK_HAREKETLERI WITH (UPDLOCK, ROWLOCK)
            WHERE sth_evraktip = 13 AND sth_tip = 0 AND sth_evrakno_seri = @seri AND sth_evrakno_sira = @sira
            ORDER BY sth_satirno
            """, new { seri, sira = istek.Sira }, tx).ToList();
        if (satirlar.Count == 0) throw new IslemHatasi($"Alış irsaliyesi bulunamadı: {seri} {istek.Sira}");
        if (satirlar.Any(s => s.FatUid != Guid.Empty)) throw new IslemHatasi("Bu irsaliyenin faturası zaten girilmiş.");

        var ilk = satirlar[0];
        var tarih = (istek.Tarih ?? ilk.Tarih).Date;
        if (tarih > DateTime.Today) throw new IslemHatasi("İleri tarihli fatura girilemez.");
        var belgeNo = string.IsNullOrWhiteSpace(istek.BelgeNo) ? ilk.BelgeNo : istek.BelgeNo.Trim();
        if (string.IsNullOrWhiteSpace(belgeNo)) throw new IslemHatasi("Fatura numarasını (belge no) yazın.");

        var fSira = yazici.SonrakiSira(conn, tx, "CARI_HESAP_HAREKETLERI", "cha_evrak_tip", Mikro.CariEvrakTip.AlisFaturasi,
                                       "cha_evrakno_seri", "", "cha_evrakno_sira");
        var chaGuid = MikroYazici.YeniGuid();
        var simdi = MikroEvrak.Simdi();
        var d = CariFaturaSatiri(yazici, chaGuid, simdi, Mikro.CariEvrakTip.AlisFaturasi, fSira, tarih, istek.Tarih is null ? ilk.BelgeTarih : tarih,
                                 belgeNo, ilk.CariKod, ilk.Srm, yazici.AlternatifKur(conn, tx), satirlar);
        d["cha_tip"] = (byte)Mikro.CariHarTip.Alacak;
        yazici.Ekle(conn, tx, "CARI_HESAP_HAREKETLERI", d);

        conn.Execute("""
            UPDATE STOK_HAREKETLERI SET sth_fat_uid = @chaGuid, sth_lastup_user = @kullanici, sth_lastup_date = @simdi
            WHERE sth_evraktip = 13 AND sth_tip = 0 AND sth_evrakno_seri = @seri AND sth_evrakno_sira = @sira
            """, new { chaGuid, kullanici = yazici.KullaniciNo, simdi, seri, sira = istek.Sira }, tx);

        return FaturaOzeti(Mikro.CariEvrakTip.AlisFaturasi, "", fSira, d);
    });

    public static FaturaSonuc Satis(MikroYazici yazici, IConfiguration config, SatisIstek istek) => yazici.Calistir((conn, tx) =>
    {
        var tarih = (istek.Tarih ?? DateTime.Today).Date;
        MikroEvrak.DepoKontrol(conn, tx, istek.DepoNo, tarih);
        var cari = MikroEvrak.Cari(conn, tx, istek.CariKod);
        // Stok ve cari satırları aynı numarayı taşır; ikisinin de en büyüğünden devam edilir.
        var sira = Math.Max(
            yazici.SonrakiSira(conn, tx, "CARI_HESAP_HAREKETLERI", "cha_evrak_tip", Mikro.CariEvrakTip.SatisFaturasi, "cha_evrakno_seri", "", "cha_evrakno_sira"),
            yazici.SonrakiSira(conn, tx, "STOK_HAREKETLERI", "sth_evraktip", Mikro.StokEvrakTip.CikisFaturasi, "sth_evrakno_seri", "", "sth_evrakno_sira"));
        var altKur = yazici.AlternatifKur(conn, tx);
        var srm = MikroEvrak.DepoSorumlulukMerkezi(conn, tx, istek.DepoNo);
        var satirlar = Hesapla(conn, tx, config, istek.Satirlar);
        var chaGuid = MikroYazici.YeniGuid();
        var sevkAdresNo = conn.ExecuteScalar<int>("SELECT cari_sevk_adres_no FROM CARI_HESAPLAR WITH (NOLOCK) WHERE cari_kod = @k",
                                                  new { k = cari.Kod }, tx);
        var irsSatirlari = new List<IrsaliyeSatiri>();

        for (var i = 0; i < satirlar.Count; i++)
        {
            var s = satirlar[i];
            var d = StokSatiri(yazici, Mikro.StokEvrakTip.CikisFaturasi, "", sira, i, tarih, tarih, istek.BelgeNo, cari, s, altKur, istek.DepoNo);
            d["sth_tip"] = (byte)Mikro.StokHarTip.Cikis;
            d["sth_fat_uid"] = chaGuid;
            d["sth_cari_srm_merkezi"] = srm;
            d["sth_stok_srm_merkezi"] = srm;
            d["sth_adres_no"] = sevkAdresNo == 0 ? 1 : sevkAdresNo;
            d["sth_fiyat_liste_no"] = Mikro.SatisFiyatListesi;
            d["sth_satis_fiyat_doviz_kuru"] = 1d;
            for (var k = 2; k <= 10; k++) d[$"sth_isk_mas{k}"] = (byte)1;
            yazici.Ekle(conn, tx, "STOK_HAREKETLERI", d);
            irsSatirlari.Add(new IrsaliyeSatiri(Guid.Empty, tarih, tarih, istek.BelgeNo ?? "", cari.Kod, srm, s.Stok.VergiPntr,
                (double)s.Tutar, s.Isk(0), s.Isk(1), s.Isk(2), s.Isk(3), s.Isk(4), 0, s.Kdv, Guid.Empty));
        }

        var simdi = MikroEvrak.Simdi();
        var c = CariFaturaSatiri(yazici, chaGuid, simdi, Mikro.CariEvrakTip.SatisFaturasi, sira, tarih, tarih, istek.BelgeNo ?? "",
                                 cari.Kod, srm, altKur, irsSatirlari);
        c["cha_tip"] = (byte)Mikro.CariHarTip.Borc;

        if (config.GetValue("Yazma:SatisEBelge", false))
        {
            var efatura = conn.ExecuteScalar<bool>("SELECT ISNULL(cari_efatura_fl, 0) FROM CARI_HESAPLAR WITH (NOLOCK) WHERE cari_kod = @k",
                                                   new { k = cari.Kod }, tx);
            var uuid = Guid.NewGuid().ToString().ToUpperInvariant();
            c["cha_ebelge_turu"] = (byte)1;
            c["cha_ebelge_Islemturu"] = (byte)(efatura ? 1 : 2);   // 1 e-fatura, 2 e-arşiv
            c["cha_uuid"] = uuid;
            yazici.Ekle(conn, tx, "E_FATURA_ISLEMLERI", new Dictionary<string, object?>
            {
                ["efi_Guid"] = MikroYazici.YeniGuid(),
                ["efi_fileid"] = (short)559,
                ["efi_create_user"] = yazici.KullaniciNo,
                ["efi_create_date"] = simdi,
                ["efi_lastup_user"] = yazici.KullaniciNo,
                ["efi_lastup_date"] = simdi,
                ["efi_evrakno_seri"] = "",
                ["efi_evrakno_sira"] = sira,
                ["efi_evrak_tipi"] = (byte)Mikro.CariEvrakTip.SatisFaturasi,
                ["efi_uuid"] = uuid,
                ["efi_efaturaolustu_fl"] = true,
                ["efi_efaturaolusturanKulNo"] = yazici.KullaniciNo,
                ["efi_efaturaolusturmatarihi"] = simdi,
                ["efi_efaturaislem_tipi"] = (byte)1,
                ["efi_carikod"] = cari.Kod,
            });
        }
        yazici.Ekle(conn, tx, "CARI_HESAP_HAREKETLERI", c);
        return FaturaOzeti(Mikro.CariEvrakTip.SatisFaturasi, "", sira, c);
    });

    private static Dictionary<string, object?> StokSatiri(MikroYazici yazici, int evrakTip, string seri, int sira, int satir,
        DateTime tarih, DateTime belgeTarih, string? belgeNo, MikroEvrak.CariBilgi cari, Hesap s, double altKur, int depoNo)
    {
        var simdi = MikroEvrak.Simdi();
        return new Dictionary<string, object?>
        {
            ["sth_Guid"] = MikroYazici.YeniGuid(),
            ["sth_fileid"] = (short)16,
            ["sth_create_user"] = yazici.KullaniciNo,
            ["sth_create_date"] = simdi,
            ["sth_lastup_user"] = yazici.KullaniciNo,
            ["sth_lastup_date"] = simdi,
            ["sth_tarih"] = tarih,
            ["sth_cins"] = (byte)Mikro.StokHarCins.Toptan,
            ["sth_normal_iade"] = (byte)0,
            ["sth_evraktip"] = (byte)evrakTip,
            ["sth_evrakno_seri"] = seri,
            ["sth_evrakno_sira"] = sira,
            ["sth_satirno"] = satir,
            ["sth_belge_no"] = MikroEvrak.Kes(belgeNo?.Trim(), 50),
            ["sth_belge_tarih"] = belgeTarih.Date,
            ["sth_stok_kod"] = s.Stok.Kod,
            ["sth_cari_kodu"] = cari.Kod,
            ["sth_har_doviz_kuru"] = 1d,
            ["sth_alt_doviz_kuru"] = altKur,
            ["sth_stok_doviz_kuru"] = 1d,
            ["sth_miktar"] = (double)s.Miktar,
            ["sth_miktar2"] = (double)s.Miktar,
            ["sth_birim_pntr"] = (byte)1,
            ["sth_tutar"] = (double)s.Tutar,
            ["sth_iskonto1"] = s.Isk(0),
            ["sth_iskonto2"] = s.Isk(1),
            ["sth_iskonto3"] = s.Isk(2),
            ["sth_iskonto4"] = s.Isk(3),
            ["sth_iskonto5"] = s.Isk(4),
            ["sth_vergi_pntr"] = (byte)s.Stok.VergiPntr,
            ["sth_vergi"] = s.Kdv,
            ["sth_giris_depo_no"] = depoNo,
            ["sth_cikis_depo_no"] = depoNo,
            ["sth_malkbl_sevk_tarihi"] = tarih,
            ["sth_adres_no"] = 1,
        };
    }

    /// <summary>Fatura cari satırı: ara toplam brüt, iskontolar ayrı, KDV göstergeye göre cha_vergiN'de.</summary>
    private static Dictionary<string, object?> CariFaturaSatiri(MikroYazici yazici, Guid guid, DateTime simdi, int evrakTip, int sira,
        DateTime tarih, DateTime belgeTarih, string belgeNo, string cariKod, string srm, double altKur, List<IrsaliyeSatiri> satirlar)
    {
        var ara = satirlar.Sum(s => s.Tutar);
        var isk = new[]
        {
            satirlar.Sum(s => s.Isk1), satirlar.Sum(s => s.Isk2), satirlar.Sum(s => s.Isk3),
            satirlar.Sum(s => s.Isk4), satirlar.Sum(s => s.Isk5), satirlar.Sum(s => s.Isk6),
        }.Select(x => Math.Round(x, 10)).ToArray();
        var d = new Dictionary<string, object?>
        {
            ["cha_Guid"] = guid,
            ["cha_fileid"] = (short)51,
            ["cha_create_user"] = yazici.KullaniciNo,
            ["cha_create_date"] = simdi,
            ["cha_lastup_user"] = yazici.KullaniciNo,
            ["cha_lastup_date"] = simdi,
            ["cha_evrak_tip"] = (byte)evrakTip,
            ["cha_evrakno_seri"] = "",
            ["cha_evrakno_sira"] = sira,
            ["cha_tarihi"] = tarih,
            ["cha_cinsi"] = (byte)6,            // mal faturası
            ["cha_belge_no"] = MikroEvrak.Kes(belgeNo, 50),
            ["cha_belge_tarih"] = belgeTarih.Date,
            ["cha_kod"] = cariKod,
            ["cha_ciro_cari_kodu"] = cariKod,
            ["cha_d_kur"] = 1d,
            ["cha_altd_kur"] = altKur,
            ["cha_srmrkkodu"] = srm,
            ["cha_karsid_kur"] = 1d,
            ["cha_aratoplam"] = Math.Round(ara, 2),
            ["cha_adres_no"] = 1,
        };
        for (var k = 0; k < 6; k++) if (isk[k] != 0) d[$"cha_ft_iskonto{k + 1}"] = isk[k];
        var kdvToplam = 0d;
        foreach (var grup in satirlar.GroupBy(s => s.VergiPntr).Where(x => x.Key > 0))
        {
            var v = Math.Round(grup.Sum(s => s.Vergi), 10);
            d[$"cha_vergi{grup.Key}"] = v;
            kdvToplam += v;
        }
        d["cha_meblag"] = Math.Round(Math.Round(ara, 2) - isk.Sum() + kdvToplam, 6);
        return d;
    }

    private static FaturaSonuc FaturaOzeti(int evrakTip, string seri, int sira, Dictionary<string, object?> d)
    {
        var ara = (decimal)(double)d["cha_aratoplam"]!;
        var isk = Enumerable.Range(1, 6).Sum(k => d.TryGetValue($"cha_ft_iskonto{k}", out var v) ? (decimal)(double)v! : 0m);
        var toplam = (decimal)(double)d["cha_meblag"]!;
        return new FaturaSonuc(evrakTip, seri, sira, ara, Math.Round(isk, 2), Math.Round(toplam - ara + isk, 2), Math.Round(toplam, 2));
    }
}
