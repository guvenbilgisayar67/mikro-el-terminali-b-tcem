using System.Security.Claims;
using Butcem.Api.Infrastructure;
using Dapper;
using Microsoft.Extensions.Caching.Memory;

namespace Butcem.Api.Features;

/// <summary>Uygulamanın kendi kullanıcıları (ButcemApp.Kullanicilar). Mikro kullanıcıları kullanılmaz.</summary>
public static class Kullanicilar
{
    public sealed record GirisIstegi(string KullaniciAdi, string Sifre);
    public sealed record GirisCevabi(string Token, string AdSoyad, string Rol, int? DepoNo, string[] Yetkiler);
    public sealed record Ben(string KullaniciAdi, string AdSoyad, string Rol, int? DepoNo, string[] Yetkiler);
    public sealed record Kullanici(int Id, string KullaniciAdi, string AdSoyad, string Rol, int? DepoNo, bool Aktif, DateTime? SonGiris, string[] Yetkiler);
    public sealed record KullaniciKaydi(string KullaniciAdi, string AdSoyad, string Rol, int? DepoNo, bool Aktif, string? Sifre, string[]? Yetkiler);
    public sealed record SifreDegistir(string EskiSifre, string YeniSifre);
    public sealed record CihazKaydi(string? Ad, string Durum);

    private sealed record Kayit(int Id, string KullaniciAdi, string SifreHash, string AdSoyad, string Rol, int? DepoNo, bool Aktif, string? Yetkiler);
    private sealed record Liste(int Id, string KullaniciAdi, string AdSoyad, string Rol, int? DepoNo, bool Aktif, DateTime? SonGiris, string? Yetkiler);

    public static void Map(WebApplication app)
    {
        // Giriş ekranı: cihazın IP'si hangi mağazanın ağında (terminal girişten önce mağaza adını gösterir).
        app.MapGet("/api/giris/konum", (HttpContext http, Db db, IMemoryCache onbellek) =>
        {
            var ip = http.Connection.RemoteIpAddress;
            var (acik, depo) = MagazaAglari.Bul(db, onbellek, ip);
            // Terminal: cihazı kaydeder, eşleştirme durumunu ve kodunu döner.
            var cihazId = Cihazlar.Kimlik(http.Request);
            var cihaz = cihazId is null ? null : Cihazlar.Kaydet(db, onbellek, http.Request, cihazId, null);
            return Results.Ok(new
            {
                ip = MagazaAglari.Yazi(ip), kontrol = acik, depoNo = depo, depoAdi = depo is null ? null : DepoAdi(db, depo.Value),
                cihaz = cihaz is null ? null : new { cihaz.Durum, cihaz.Kod, cihaz.Ad, cihaz.Kontrol, cihaz.Izinli },
            });
        })
        .AllowAnonymous()
        .WithTags("Giriş");

        app.MapPost("/api/giris", (GirisIstegi g, HttpContext http, Db db, IMemoryCache onbellek, TokenServisi tokens, IslemLogu log) =>
        {
            using var conn = db.App();
            var k = conn.QuerySingleOrDefault<Kayit>(
                "SELECT Id, KullaniciAdi, SifreHash, AdSoyad, Rol, DepoNo, Aktif, Yetkiler FROM Kullanicilar WHERE KullaniciAdi = @KullaniciAdi",
                new { g.KullaniciAdi });
            if (k is null || !k.Aktif || !BCrypt.Net.BCrypt.Verify(g.Sifre, k.SifreHash))
            {
                log.Yaz(null, "giris_hatali", new { g.KullaniciAdi });
                return Results.Unauthorized();
            }
            // Mağaza ağı kontrolü (MagazaAglari): terminal ve mağaza kullanıcısı yalnız tanımlı ağdan girer, mağaza IP'den bulunur.
            var terminal = Cihazlar.TerminalMi(http.Request);
            var ip = http.Connection.RemoteIpAddress;
            // Cihaz eşleştirme: terminal yalnız merkezin onayladığı cihazdan girer (Yönetim › Cihazlar).
            var cihazId = terminal ? Cihazlar.Kimlik(http.Request) : null;
            if (terminal)
            {
                var c = cihazId is null ? null : Cihazlar.Kaydet(db, onbellek, http.Request, cihazId, k.KullaniciAdi);
                if (c is null ? !Cihazlar.Izinli(db, onbellek, null) : !c.Izinli)
                {
                    log.Yaz(k.Id, "giris_cihaz_red", new { cihazId, durum = c?.Durum });
                    throw new IslemHatasi(c is null
                        ? "Bu uygulama sürümü cihaz eşleştirmeyi desteklemiyor; terminale yeni sürümü kurun."
                        : c.Durum == "engelli" ? "Bu cihaz merkez tarafından engellendi."
                        : $"Bu cihaz merkezde onaylı değil. Eşleştirme kodu: {c.Kod}. Merkez, panelde Yönetim › Cihazlar'dan onaylamalı.");
                }
            }
            int? konum = null;
            if (terminal || k.Rol == Roller.Magaza)
            {
                var (acik, ipDepo) = MagazaAglari.Bul(db, onbellek, ip);
                if (acik)
                {
                    if (ipDepo is null)
                    {
                        log.Yaz(k.Id, "giris_ag_red", new { ip = MagazaAglari.Yazi(ip) });
                        throw new IslemHatasi($"Bu ağdan ({MagazaAglari.Yazi(ip)}) giriş izni yok. Merkez, panelde Yönetim › Mağaza ağları'na bu ağı eklemeli.");
                    }
                    if (k.Rol == Roller.Magaza && (ipDepo == 0 || (k.DepoNo is not null && k.DepoNo != ipDepo)))
                    {
                        log.Yaz(k.Id, "giris_ag_red", new { ip = MagazaAglari.Yazi(ip), ipDepo });
                        throw new IslemHatasi(ipDepo == 0
                            ? "Mağaza kullanıcısı merkez ağından giremez."
                            : $"Bu kullanıcı {DepoAdi(db, k.DepoNo!.Value)} mağazasına bağlı; cihaz {DepoAdi(db, ipDepo.Value)} ağında ({MagazaAglari.Yazi(ip)}).");
                    }
                    konum = ipDepo;
                }
            }
            var depo = k.Rol == Roller.Magaza ? k.DepoNo ?? (konum is > 0 ? konum : null) : konum is > 0 ? konum : null;
            if (k.Rol == Roller.Magaza && depo is null)
                throw new IslemHatasi("Bu kullanıcının mağazası cihazın ağından belirlenir; önce panelde mağaza ağlarını tanımlayın.");
            conn.Execute("UPDATE Kullanicilar SET SonGiris = SYSDATETIME() WHERE Id = @Id", new { k.Id });
            log.Yaz(k.Id, "giris", new { ip = MagazaAglari.Yazi(ip), konum, terminal });
            return Results.Ok(new GirisCevabi(tokens.Uret(k.Id, k.KullaniciAdi, konum, terminal, cihazId), k.AdSoyad, k.Rol, depo, Yetkiler.Coz(k.Rol, k.Yetkiler)));
        })
        .AllowAnonymous()
        .WithTags("Giriş");

        app.MapPost("/api/sifre", (SifreDegistir s, ClaimsPrincipal user, Db db) =>
        {
            if (s.YeniSifre.Length < 8) return Results.BadRequest("Yeni şifre en az 8 karakter olmalı.");
            using var conn = db.App();
            var hash = conn.ExecuteScalar<string>("SELECT SifreHash FROM Kullanicilar WHERE Id = @id", new { id = user.Id() });
            if (hash is null || !BCrypt.Net.BCrypt.Verify(s.EskiSifre, hash)) return Results.BadRequest("Eski şifre yanlış.");
            conn.Execute("UPDATE Kullanicilar SET SifreHash = @h WHERE Id = @id",
                new { h = BCrypt.Net.BCrypt.HashPassword(s.YeniSifre), id = user.Id() });
            return Results.NoContent();
        })
        .RequireAuthorization(Roller.Herkes)
        .WithTags("Giriş");

        // Panel ve terminal açılışta güncel yetkileri buradan alır (yetki değişikliği yeniden giriş gerektirmez).
        app.MapGet("/api/ben", (ClaimsPrincipal user, Db db) =>
        {
            using var conn = db.App();
            var ad = conn.ExecuteScalar<string>("SELECT AdSoyad FROM Kullanicilar WHERE Id = @id", new { id = user.Id() }) ?? "";
            var rol = user.FindFirstValue(ClaimTypes.Role) ?? "";
            // Merkez / admin terminalde mağaza ağındaysa o mağaza varsayılan olur (kısıtlama yalnız mağaza kullanıcısında).
            return Results.Ok(new Ben(user.Identity!.Name!, ad, rol, user.Depo() ?? user.Konum(),
                user.FindAll(Yetkiler.YetkiClaim).Select(c => c.Value).ToArray()));
        })
        .RequireAuthorization(Roller.Herkes)
        .WithTags("Giriş");

        var g = app.MapGroup("/api/kullanicilar").RequireAuthorization(Roller.Admin).WithTags("Yönetim");

        g.MapGet("/", (Db db) =>
        {
            using var conn = db.App();
            return Results.Ok(conn.Query<Liste>(
                "SELECT Id, KullaniciAdi, AdSoyad, Rol, DepoNo, Aktif, SonGiris, Yetkiler FROM Kullanicilar ORDER BY KullaniciAdi")
                .Select(k => new Kullanici(k.Id, k.KullaniciAdi, k.AdSoyad, k.Rol, k.DepoNo, k.Aktif, k.SonGiris, Yetkiler.Coz(k.Rol, k.Yetkiler))));
        });

        // Mağaza ağları: tümü birlikte kaydedilir.
        g.MapGet("/aglar", (Db db) => Results.Ok(MagazaAglari.Liste(db)));
        g.MapPut("/aglar", (List<MagazaAglari.Ag> aglar, HttpContext http, ClaimsPrincipal user, Db db, IMemoryCache onbellek, IslemLogu log) =>
        {
            var hatali = aglar.Where(a => MagazaAglari.Coz(a.Aralik) is null).Select(a => a.Aralik).ToList();
            if (hatali.Count > 0) throw new IslemHatasi("Anlaşılmayan aralık: " + string.Join(", ", hatali) + ". Örnek: 192.168.1.XX ya da 192.168.1.0/24");
            if (aglar.Any(a => a.DepoNo < 0)) throw new IslemHatasi("Depo seçin.");
            using var conn = db.App();
            using var tx = conn.BeginTransaction();
            conn.Execute("DELETE FROM MagazaAglari", transaction: tx);
            conn.Execute("INSERT INTO MagazaAglari (DepoNo, Aralik, Aciklama) VALUES (@DepoNo, @Aralik, @Aciklama)",
                aglar.Select(a => new { a.DepoNo, Aralik = a.Aralik.Trim(), Aciklama = string.IsNullOrWhiteSpace(a.Aciklama) ? null : a.Aciklama.Trim() }), tx);
            tx.Commit();
            MagazaAglari.Unut(onbellek);
            log.Yaz(user.Id(), "magaza_aglari", aglar);
            var (_, benim) = MagazaAglari.Bul(db, onbellek, http.Connection.RemoteIpAddress);
            return Results.Ok(new { kayit = aglar.Count, ip = MagazaAglari.Yazi(http.Connection.RemoteIpAddress), depo = benim });
        });

        // El terminali eşleştirme.
        g.MapGet("/cihazlar", (Db db) => Results.Ok(Cihazlar.Liste(db)));
        g.MapPut("/cihazlar/{id:int}", (int id, CihazKaydi c, ClaimsPrincipal user, Db db, IMemoryCache onbellek, IslemLogu log) =>
        {
            if (c.Durum is not ("bekliyor" or "onayli" or "engelli")) throw new IslemHatasi("Durum: bekliyor, onayli ya da engelli.");
            using var conn = db.App();
            var cihazId = conn.ExecuteScalar<string?>("""
                UPDATE Cihazlar SET Ad = @ad, Durum = @Durum,
                       OnaylayanId = CASE WHEN Durum <> @Durum THEN @kid ELSE OnaylayanId END,
                       OnayZamani = CASE WHEN Durum <> @Durum THEN SYSDATETIME() ELSE OnayZamani END
                OUTPUT inserted.CihazId WHERE Id = @id
                """, new { id, ad = string.IsNullOrWhiteSpace(c.Ad) ? null : c.Ad.Trim()[..Math.Min(60, c.Ad.Trim().Length)], c.Durum, kid = user.Id() })
                ?? throw new IslemHatasi("Cihaz bulunamadı.");
            Cihazlar.Unut(onbellek, cihazId);
            log.Yaz(user.Id(), "cihaz", new { id, c });
            return Results.NoContent();
        });
        g.MapDelete("/cihazlar/{id:int}", (int id, ClaimsPrincipal user, Db db, IMemoryCache onbellek, IslemLogu log) =>
        {
            using var conn = db.App();
            var cihazId = conn.ExecuteScalar<string?>("DELETE FROM Cihazlar OUTPUT deleted.CihazId WHERE Id = @id", new { id });
            Cihazlar.Unut(onbellek, cihazId);
            log.Yaz(user.Id(), "cihaz_sil", new { id });
            return Results.NoContent();
        });

        // Yönetim ekranındaki yetki kutucukları.
        g.MapGet("/yetkiler", () => Results.Ok(Yetkiler.Liste.Select(y => new { kod = y.Kod, ad = y.Ad })));

        g.MapPost("/", (KullaniciKaydi k, Db db) =>
        {
            if (Dogrula(k, yeni: true) is { } hata) return Results.BadRequest(hata);
            using var conn = db.App();
            var id = conn.ExecuteScalar<int>("""
                INSERT INTO Kullanicilar (KullaniciAdi, SifreHash, AdSoyad, Rol, DepoNo, Aktif, Yetkiler)
                OUTPUT INSERTED.Id VALUES (@KullaniciAdi, @hash, @AdSoyad, @Rol, @DepoNo, @Aktif, @yetkiler);
                """, new { k.KullaniciAdi, hash = BCrypt.Net.BCrypt.HashPassword(k.Sifre), k.AdSoyad, k.Rol, DepoNo = Depo(k), k.Aktif, yetkiler = Sutun(k) });
            return Results.Created($"/api/kullanicilar/{id}", new { id });
        });

        g.MapPut("/{id:int}", (int id, KullaniciKaydi k, ClaimsPrincipal user, Db db, IMemoryCache onbellek) =>
        {
            if (Dogrula(k, yeni: false) is { } hata) return Results.BadRequest(hata);
            if (id == user.Id() && (k.Rol != Roller.Admin || !k.Aktif))
                return Results.BadRequest("Kendi yönetici yetkinizi kaldıramaz, kendinizi pasife alamazsınız.");
            using var conn = db.App();
            var n = conn.Execute("""
                UPDATE Kullanicilar SET KullaniciAdi = @KullaniciAdi, AdSoyad = @AdSoyad, Rol = @Rol, DepoNo = @DepoNo,
                       Aktif = @Aktif, Yetkiler = @yetkiler, SifreHash = COALESCE(@hash, SifreHash)
                WHERE Id = @id;
                """, new { id, k.KullaniciAdi, k.AdSoyad, k.Rol, DepoNo = Depo(k), k.Aktif, yetkiler = Sutun(k),
                           hash = string.IsNullOrEmpty(k.Sifre) ? null : BCrypt.Net.BCrypt.HashPassword(k.Sifre) });
            KullaniciYukleyici.Unut(onbellek, id);
            return n == 0 ? Results.NotFound() : Results.NoContent();
        });
    }

    private static string? Dogrula(KullaniciKaydi k, bool yeni)
    {
        if (string.IsNullOrWhiteSpace(k.KullaniciAdi)) return "Kullanıcı adı boş olamaz.";
        if (k.Rol is not (Roller.Admin or Roller.Merkez or Roller.Magaza)) return "Rol: admin, merkez ya da magaza.";
        if (k.Rol == Roller.Magaza && k.Yetkiler?.Contains(Yetkiler.Ciro) == true)
            return "Günün cirosu tüm mağazaları gösterir; mağaza kullanıcısına verilemez.";
        if (k.Rol == Roller.Magaza && k.Yetkiler?.Contains(Yetkiler.SayimOnay) == true)
            return "Sayım onayı merkezde verilir; mağaza kullanıcısına verilemez.";
        if (k.Rol != Roller.Admin && k.Yetkiler is not { Length: > 0 }) return "En az bir yetki seçin.";
        if (yeni && (k.Sifre is null || k.Sifre.Length < 8)) return "Şifre en az 8 karakter olmalı.";
        if (!yeni && k.Sifre is { Length: > 0 and < 8 }) return "Şifre en az 8 karakter olmalı.";
        return null;
    }

    // Mağaza kullanıcısında depo boşsa mağaza girişte cihazın ağından (MagazaAglari) belirlenir.
    private static int? Depo(KullaniciKaydi k) => k.Rol == Roller.Magaza ? k.DepoNo : null;

    private static string DepoAdi(Db db, int no)
    {
        if (no == 0) return "Merkez";
        try
        {
            using var m = db.Mikro();
            return m.ExecuteScalar<string?>("SELECT dep_adi FROM DEPOLAR WITH (NOLOCK) WHERE dep_no = @no", new { no })?.Trim() ?? $"Depo {no}";
        }
        catch (Exception) { return $"Depo {no}"; }
    }

    // Admin için sütun boş kalır (her şeye yetkili); diğerlerinde seçilen yetkiler.
    private static string? Sutun(KullaniciKaydi k) =>
        k.Rol == Roller.Admin ? null : string.Join(',', Yetkiler.Coz(k.Rol, string.Join(',', k.Yetkiler ?? [])));
}
