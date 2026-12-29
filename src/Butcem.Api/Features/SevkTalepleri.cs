using System.Security.Claims;
using Butcem.Api.Infrastructure;
using Dapper;

namespace Butcem.Api.Features;

/// <summary>
/// Depolar arası sevkte karşı depo onayı.
///   1. Gönderen depo sevki "yola çıkarır": ButcemApp.SevkTalepleri'ne yazılır, Mikro'ya henüz bir şey yazılmaz (durum yolda).
///      Teslim alınmadığı sürece gönderen geri çekebilir (iptal).
///   2. Alan depo terminalde malı okutarak teslim alır. Her ürünün gelen miktarı gönderilene eşitse sevk fişi hemen Mikro'ya
///      (DepoSevk.Kaydet: STOK_HAREKETLERI, evrak tipi 2, hareket tipi 2, cins 6) teslim günü tarihiyle yazılır (islendi).
///   3. Fark varsa (eksik, fazla ya da sevkte olmayan ürün) sevk merkezin onayına düşer (fark). Sevk onay yetkisi olan
///      Mikro'ya yazılacak miktarı seçip onaylar ya da sevki reddeder (iptal, Mikro'ya yazılmaz).
/// Mikro yazımı hata verirse durum eski haline döner, işlem tekrar denenebilir.
/// </summary>
public static class SevkTalepleri
{
    public const string Seri = "SVK";

    public sealed record Ozet(int Id, int CikisDepo, string CikisAdi, int GirisDepo, string GirisAdi, DateTime Tarih, string Durum,
                              string Olusturan, DateTime Zaman, string? TeslimAlan, DateTime? TeslimZamani, string? Onaylayan,
                              DateTime? OnayZamani, string? Aciklama, string? MikroSeri, int? MikroSira,
                              int SatirSayisi, decimal Gonderilen, decimal? Gelen, int FarkSayisi);

    public sealed record Satir(int SatirNo, string StokKodu, string UrunAdi, string Birim, decimal Miktar, decimal? GelenMiktar, decimal? OnayMiktar)
    {
        public string Barkod { get; init; } = "";
    }

    public sealed record Detay(Ozet Sevk, List<Satir> Satirlar);

    public sealed record TeslimSatiri(string Urun, decimal Miktar);
    public sealed record TeslimIstek(List<TeslimSatiri>? Satirlar);
    public sealed record TeslimSonuc(int Id, string Durum, int FarkSayisi, string? MikroSeri, int? MikroSira);

    public sealed record OnaySatiri(string StokKodu, decimal Miktar);
    public sealed record OnayIstek(List<OnaySatiri>? Satirlar);
    public sealed record AciklamaIstek(string? Sebep);

    public static void Map(WebApplication app)
    {
        var g = app.MapGroup("/api/sevk/talep").RequireYetki(Yetkiler.Sevk, Yetkiler.SevkOnay).WithTags("Depolar arası sevk teslim");

        // Panel ve terminal: sevkler. Mağaza kullanıcısı yalnız kendi deposundan çıkan ya da deposuna gelenleri görür.
        // yon: gelen (giriş deposu), giden (çıkış deposu); depo verilmezse mağaza kullanıcısının deposu.
        g.MapGet("/", (string? durum, int? depo, string? yon, DateTime? bas, ClaimsPrincipal user, Db db) =>
        {
            if (user.MagazaKullanicisi()) depo = user.Depo();
            var durumlar = string.IsNullOrWhiteSpace(durum) ? null : durum.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
            using var conn = db.App();
            var liste = conn.Query<Ozet>(OzetSql + """
                WHERE (@hepsi = 1 OR t.Durum IN @durumlar)
                  AND (@depo IS NULL OR (@yon = 'gelen' AND t.GirisDepo = @depo) OR (@yon = 'giden' AND t.CikisDepo = @depo)
                       OR (@yon = '' AND (t.GirisDepo = @depo OR t.CikisDepo = @depo)))
                  AND (t.Zaman >= @bas OR t.Durum IN ('yolda', 'fark', 'yaziliyor'))
                """ + GrupSql + """
                ORDER BY CASE t.Durum WHEN 'fark' THEN 0 WHEN 'yolda' THEN 1 ELSE 2 END, t.Zaman DESC
                """, new { hepsi = durumlar is null ? 1 : 0, durumlar = durumlar ?? [""], depo, yon = yon ?? "",
                           bas = (bas ?? DateTime.Today.AddDays(-60)).Date }).ToList();
            return Results.Ok(DepoAdlari(db, liste));
        });

        // Terminal ana menü rozeti: deponuza yolda olan sevk sayısı.
        g.MapGet("/gelen-sayisi", (int? depo, ClaimsPrincipal user, Db db) =>
        {
            if (user.MagazaKullanicisi()) depo = user.Depo();
            if (depo is null) return Results.Ok(new { sayi = 0 });
            using var conn = db.App();
            return Results.Ok(new { sayi = conn.ExecuteScalar<int>("SELECT COUNT(*) FROM SevkTalepleri WHERE Durum = 'yolda' AND GirisDepo = @depo", new { depo }) });
        });

        g.MapGet("/{id:int}", (int id, ClaimsPrincipal user, Db db) => Results.Ok(DetayOku(db, user, id, true)));

        g.MapPost("/{id:int}/teslim", (int id, TeslimIstek istek, ClaimsPrincipal user, Db db, MikroYazici yazici, IslemLogu log) =>
        {
            var sonuc = TeslimAl(db, yazici, user, id, istek);
            log.Yaz(user.Id(), "sevk_teslim", new { id, istek, sonuc });
            return Results.Ok(sonuc);
        }).RequireYetki(Yetkiler.Sevk);

        g.MapPost("/{id:int}/geri-cek", (int id, AciklamaIstek istek, ClaimsPrincipal user, Db db, IslemLogu log) =>
        {
            var d = DetayOku(db, user, id, false);
            if (user.MagazaKullanicisi() && user.Depo() != d.Sevk.CikisDepo) throw new IslemHatasi("Yalnız kendi deponuzdan çıkan sevki geri çekebilirsiniz.");
            using var conn = db.App();
            var n = conn.Execute("""
                UPDATE SevkTalepleri SET Durum = 'iptal', OnaylayanId = @kid, OnayZamani = SYSDATETIME(), Aciklama = @sebep
                WHERE Id = @id AND Durum = 'yolda'
                """, new { id, kid = user.Id(), sebep = Kes("Geri çekildi" + (string.IsNullOrWhiteSpace(istek.Sebep) ? "" : ": " + istek.Sebep.Trim()), 200) });
            if (n == 0) throw new IslemHatasi("Sevk yolda değil; teslim alınmış ya da iptal edilmiş.");
            log.Yaz(user.Id(), "sevk_geri_cek", new { id, istek });
            return Results.Ok();
        }).RequireYetki(Yetkiler.Sevk);

        g.MapPost("/{id:int}/onayla", (int id, OnayIstek istek, ClaimsPrincipal user, Db db, MikroYazici yazici, IslemLogu log) =>
        {
            var sonuc = Onayla(db, yazici, user, id, istek);
            log.Yaz(user.Id(), "sevk_onay", new { id, istek, sonuc });
            return Results.Ok(sonuc);
        }).RequireYetki(Yetkiler.SevkOnay);

        g.MapPost("/{id:int}/reddet", (int id, AciklamaIstek istek, ClaimsPrincipal user, Db db, IslemLogu log) =>
        {
            using var conn = db.App();
            var n = conn.Execute("""
                UPDATE SevkTalepleri SET Durum = 'iptal', OnaylayanId = @kid, OnayZamani = SYSDATETIME(), Aciklama = @sebep
                WHERE Id = @id AND Durum IN ('fark', 'yolda')
                """, new { id, kid = user.Id(), sebep = Kes("Reddedildi" + (string.IsNullOrWhiteSpace(istek.Sebep) ? "" : ": " + istek.Sebep.Trim()), 200) });
            if (n == 0) throw new IslemHatasi("Sevk onay bekleyen durumda değil.");
            log.Yaz(user.Id(), "sevk_red", new { id, istek });
            return Results.Ok();
        }).RequireYetki(Yetkiler.SevkOnay);
    }

    private const string OzetSql = """
        SELECT t.Id, t.CikisDepo, CAST('' AS nvarchar(60)) AS CikisAdi, t.GirisDepo, CAST('' AS nvarchar(60)) AS GirisAdi, t.Tarih, t.Durum,
               ISNULL(k.AdSoyad, '') AS Olusturan, t.Zaman, ta.AdSoyad AS TeslimAlan, t.TeslimZamani, o.AdSoyad AS Onaylayan, t.OnayZamani,
               t.Aciklama, t.MikroSeri, t.MikroSira, COUNT(s.SatirNo) AS SatirSayisi,
               CAST(ISNULL(SUM(s.Miktar), 0) AS decimal(18,3)) AS Gonderilen,
               CAST(SUM(s.GelenMiktar) AS decimal(18,3)) AS Gelen,
               SUM(CASE WHEN s.GelenMiktar IS NOT NULL AND s.GelenMiktar <> s.Miktar THEN 1 ELSE 0 END) AS FarkSayisi
        FROM SevkTalepleri t
        LEFT JOIN SevkTalepSatirlari s ON s.TalepId = t.Id
        LEFT JOIN Kullanicilar k ON k.Id = t.OlusturanId
        LEFT JOIN Kullanicilar ta ON ta.Id = t.TeslimAlanId
        LEFT JOIN Kullanicilar o ON o.Id = t.OnaylayanId

        """;

    private const string GrupSql = """

        GROUP BY t.Id, t.CikisDepo, t.GirisDepo, t.Tarih, t.Durum, k.AdSoyad, t.Zaman, ta.AdSoyad, t.TeslimZamani, o.AdSoyad, t.OnayZamani,
                 t.Aciklama, t.MikroSeri, t.MikroSira

        """;

    private static string? Kes(string? s, int n) => s is null ? null : s.Length <= n ? s : s[..n];

    /// <summary>Gönderen deponun sevki: Mikro'ya yazılmadan "yolda" olarak kaydedilir. Ürünler ve maliyet Mikro'dan doğrulanır.</summary>
    public static DepoSevk.Sonuc Olustur(Db db, ClaimsPrincipal user, DepoSevk.Istek istek)
    {
        var tarih = (istek.Tarih ?? DateTime.Today).Date;
        var satirlar = new List<(MikroEvrak.StokBilgi Stok, decimal Miktar)>();
        var tutar = 0m;
        using (var m = db.Mikro())
        {
            MikroEvrak.DepoKontrol(m, null, istek.CikisDepo, tarih);
            MikroEvrak.DepoKontrol(m, null, istek.GirisDepo, tarih);
            // Aynı ürün birden fazla okutulduysa tek satırda toplanır.
            foreach (var grup in istek.Satirlar.GroupBy(s => MikroEvrak.Stok(m, null, s.Urun).Kod))
            {
                var stok = MikroEvrak.Stok(m, null, grup.Key);
                var miktar = grup.Sum(s => s.Miktar);
                satirlar.Add((stok, miktar));
                tutar += Math.Round(MikroEvrak.SonAlisFiyati(m, null, stok.Kod, tarih) * miktar, 2);
            }
        }

        using var conn = db.App();
        using var tx = conn.BeginTransaction();
        var id = conn.ExecuteScalar<int>("""
            INSERT INTO SevkTalepleri (CikisDepo, GirisDepo, Tarih, OlusturanId) OUTPUT INSERTED.Id VALUES (@CikisDepo, @GirisDepo, @tarih, @kid)
            """, new { istek.CikisDepo, istek.GirisDepo, tarih, kid = user.Id() }, tx);
        conn.Execute("""
            INSERT INTO SevkTalepSatirlari (TalepId, SatirNo, StokKodu, UrunAdi, Birim, Miktar) VALUES (@id, @SatirNo, @StokKodu, @UrunAdi, @Birim, @Miktar)
            """, satirlar.Select((s, i) => new { id, SatirNo = i, StokKodu = s.Stok.Kod, UrunAdi = Kes(s.Stok.Ad.Trim(), 127) ?? "",
                                                  Birim = Kes(s.Stok.Birim ?? "", 20), s.Miktar }), tx);
        tx.Commit();
        return new DepoSevk.Sonuc(Seri, id, satirlar.Count, tutar) { Yolda = true };
    }

    private static List<Ozet> DepoAdlari(Db db, List<Ozet> liste)
    {
        if (liste.Count == 0) return liste;
        using var m = db.Mikro();
        var adlar = m.Query<(int No, string Ad)>("SELECT dep_no, dep_adi FROM DEPOLAR WITH (NOLOCK)").ToDictionary(x => x.No, x => x.Ad?.Trim() ?? "");
        return liste.Select(o => o with { CikisAdi = adlar.GetValueOrDefault(o.CikisDepo, ""), GirisAdi = adlar.GetValueOrDefault(o.GirisDepo, "") }).ToList();
    }

    public static Detay DetayOku(Db db, ClaimsPrincipal user, int id, bool barkodlar)
    {
        Ozet t;
        List<Satir> satirlar;
        using (var conn = db.App())
        {
            t = conn.QuerySingleOrDefault<Ozet>(OzetSql + "WHERE t.Id = @id" + GrupSql, new { id }) ?? throw new IslemHatasi("Sevk bulunamadı.");
            satirlar = conn.Query<Satir>("""
                SELECT SatirNo, StokKodu, UrunAdi, Birim, Miktar, GelenMiktar, OnayMiktar FROM SevkTalepSatirlari WHERE TalepId = @id ORDER BY SatirNo
                """, new { id }).ToList();
        }
        if (user.MagazaKullanicisi() && user.Depo() != t.CikisDepo && user.Depo() != t.GirisDepo)
            throw new IslemHatasi("Bu sevk deponuzla ilgili değil.");
        t = DepoAdlari(db, [t])[0];
        if (barkodlar && satirlar.Count > 0)
        {
            using var m = db.Mikro();
            var b = m.Query<(string Kod, string Barkod)>("""
                SELECT bar_stokkodu, MIN(bar_kodu) FROM BARKOD_TANIMLARI WITH (NOLOCK) WHERE bar_stokkodu IN @kodlar GROUP BY bar_stokkodu
                """, new { kodlar = satirlar.Select(s => s.StokKodu).Distinct().ToList() }).ToDictionary(x => x.Kod, x => x.Barkod);
            satirlar = satirlar.Select(s => s with { Barkod = b.GetValueOrDefault(s.StokKodu, s.StokKodu) }).ToList();
        }
        return new Detay(t, satirlar);
    }

    /// <summary>
    /// Alan depo malı karşıladı. Okutulmayan ürün 0 gelmiş sayılır; sevkte olmayan okutulan ürün yeni satır olur.
    /// Fark yoksa Mikro'ya hemen yazılır, varsa merkez onayına düşer.
    /// </summary>
    public static TeslimSonuc TeslimAl(Db db, MikroYazici yazici, ClaimsPrincipal user, int id, TeslimIstek istek)
    {
        var d = DetayOku(db, user, id, false);
        var t = d.Sevk;
        user.DepoYetkisi(t.GirisDepo);
        if (t.Durum != "yolda")
            throw new IslemHatasi(t.Durum == "iptal" ? "Bu sevk geri çekilmiş ya da iptal edilmiş." : "Bu sevk zaten teslim alınmış.");
        var okunan = istek.Satirlar ?? [];
        if (okunan.Any(s => s.Miktar < 0 || s.Miktar > 1_000_000)) throw new IslemHatasi("Miktar geçersiz.");
        if (okunan.Count > 1000) throw new IslemHatasi("Çok fazla satır.");

        // Okutulanlar stok koduna çevrilip toplanır.
        var gelen = new Dictionary<string, decimal>();
        var yeniler = new List<(MikroEvrak.StokBilgi Stok, decimal Miktar)>();
        using (var m = db.Mikro())
        {
            foreach (var s in okunan.Where(s => s.Miktar > 0))
            {
                var kod = d.Satirlar.FirstOrDefault(x => x.StokKodu == s.Urun)?.StokKodu ?? MikroEvrak.Stok(m, null, s.Urun).Kod;
                gelen[kod] = Math.Round(gelen.GetValueOrDefault(kod) + s.Miktar, 3);
            }
            foreach (var kod in gelen.Keys.Where(k => d.Satirlar.All(x => x.StokKodu != k)))
                yeniler.Add((MikroEvrak.Stok(m, null, kod), gelen[kod]));
        }
        var son = d.Satirlar.Select(s => s with { GelenMiktar = gelen.GetValueOrDefault(s.StokKodu) }).ToList();
        var farkSayisi = son.Count(s => s.GelenMiktar != s.Miktar) + yeniler.Count;
        if (farkSayisi == 0 && son.All(s => s.GelenMiktar == 0)) throw new IslemHatasi("Hiç ürün okutulmadı.");

        using (var conn = db.App())
        {
            using var tx = conn.BeginTransaction();
            var n = conn.Execute("""
                UPDATE SevkTalepleri SET Durum = @durum, TeslimAlanId = @kid, TeslimZamani = SYSDATETIME() WHERE Id = @id AND Durum = 'yolda'
                """, new { id, kid = user.Id(), durum = farkSayisi == 0 ? "yaziliyor" : "fark" }, tx);
            if (n == 0) throw new IslemHatasi("Bu sevk başka biri tarafından teslim alınıyor ya da geri çekildi.");
            conn.Execute("UPDATE SevkTalepSatirlari SET GelenMiktar = @GelenMiktar WHERE TalepId = @id AND SatirNo = @SatirNo",
                         son.Select(s => new { id, s.GelenMiktar, s.SatirNo }), tx);
            var no = d.Satirlar.Count == 0 ? 0 : d.Satirlar.Max(s => s.SatirNo) + 1;
            conn.Execute("""
                INSERT INTO SevkTalepSatirlari (TalepId, SatirNo, StokKodu, UrunAdi, Birim, Miktar, GelenMiktar)
                VALUES (@id, @SatirNo, @StokKodu, @UrunAdi, @Birim, 0, @Miktar)
                """, yeniler.Select((s, i) => new { id, SatirNo = no + i, StokKodu = s.Stok.Kod, UrunAdi = Kes(s.Stok.Ad.Trim(), 127) ?? "",
                                                    Birim = Kes(s.Stok.Birim ?? "", 20), s.Miktar }), tx);
            tx.Commit();
        }
        if (farkSayisi > 0) return new TeslimSonuc(id, "fark", farkSayisi, null, null);

        var sonuc = Yaz(db, yazici, id, t, son.Select(s => (s.StokKodu, s.GelenMiktar!.Value)).ToList(), "yaziliyor", "yolda", null);
        return new TeslimSonuc(id, "islendi", 0, sonuc.Seri, sonuc.Sira);
    }

    /// <summary>Merkez farklı teslim alınan sevkte Mikro'ya yazılacak miktarı seçer (verilmeyen satırda gelen miktar).</summary>
    public static DepoSevk.Sonuc Onayla(Db db, MikroYazici yazici, ClaimsPrincipal user, int id, OnayIstek istek)
    {
        var d = DetayOku(db, user, id, false);
        if (d.Sevk.Durum != "fark")
            throw new IslemHatasi(d.Sevk.Durum == "islendi" ? "Bu sevk zaten Mikro'ya işlenmiş." : d.Sevk.Durum == "yolda" ? "Sevk henüz teslim alınmadı." : "Bu sevk onay bekleyen durumda değil.");
        var secim = (istek.Satirlar ?? []).GroupBy(s => s.StokKodu).ToDictionary(g => g.Key, g => g.First().Miktar);
        var liste = d.Satirlar.Select(s => (s.StokKodu, Miktar: secim.TryGetValue(s.StokKodu, out var x) ? x : s.GelenMiktar ?? 0)).ToList();
        if (liste.Any(s => s.Miktar < 0)) throw new IslemHatasi("Miktar negatif olamaz.");
        using (var conn = db.App())
            if (conn.Execute("UPDATE SevkTalepleri SET Durum = 'yaziliyor' WHERE Id = @id AND Durum = 'fark'", new { id }) == 0)
                throw new IslemHatasi("Bu sevk başka biri tarafından işleniyor.");
        return Yaz(db, yazici, id, d.Sevk, liste, "yaziliyor", "fark", user.Id());
    }

    /// <summary>Sevk fişini Mikro'ya yazar (teslim günü tarihiyle); hata olursa durum eski haline döner.</summary>
    private static DepoSevk.Sonuc Yaz(Db db, MikroYazici yazici, int id, Ozet t, List<(string StokKodu, decimal Miktar)> liste,
                                      string simdiki, string eski, int? onaylayan)
    {
        var yazilacak = liste.Where(s => s.Miktar > 0).ToList();
        DepoSevk.Sonuc sonuc;
        try
        {
            if (yazilacak.Count == 0) throw new IslemHatasi("Yazılacak ürün kalmadı; sevki reddedin.");
            sonuc = DepoSevk.Kaydet(yazici, new DepoSevk.Istek(t.CikisDepo, t.GirisDepo, DateTime.Today,
                yazilacak.Select(s => new DepoSevk.SatirIstek(s.StokKodu, s.Miktar, null)).ToList()));
        }
        catch
        {
            using var c = db.App();
            c.Execute("UPDATE SevkTalepleri SET Durum = @eski WHERE Id = @id AND Durum = @simdiki", new { id, eski, simdiki });
            // Teslimde fark yokken yazım hata verdiyse teslim alma da geri alınır; alan depo tekrar dener.
            if (eski == "yolda")
                c.Execute("""
                    UPDATE SevkTalepleri SET TeslimAlanId = NULL, TeslimZamani = NULL WHERE Id = @id AND Durum = 'yolda';
                    UPDATE SevkTalepSatirlari SET GelenMiktar = NULL WHERE TalepId = @id AND EXISTS (SELECT 1 FROM SevkTalepleri WHERE Id = @id AND Durum = 'yolda');
                    """, new { id });
            throw;
        }
        using (var conn = db.App())
        {
            using var tx = conn.BeginTransaction();
            conn.Execute("UPDATE SevkTalepSatirlari SET OnayMiktar = @Miktar WHERE TalepId = @id AND StokKodu = @StokKodu",
                         liste.Select(s => new { id, s.StokKodu, s.Miktar }), tx);
            conn.Execute("""
                UPDATE SevkTalepleri SET Durum = 'islendi', MikroSeri = @Seri, MikroSira = @Sira,
                       OnaylayanId = ISNULL(@onaylayan, OnaylayanId), OnayZamani = CASE WHEN @onaylayan IS NULL THEN OnayZamani ELSE SYSDATETIME() END
                WHERE Id = @id
                """, new { id, sonuc.Seri, sonuc.Sira, onaylayan }, tx);
            tx.Commit();
        }
        return sonuc;
    }
}
