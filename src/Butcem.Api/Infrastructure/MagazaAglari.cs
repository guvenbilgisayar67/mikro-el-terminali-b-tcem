using System.Net;
using System.Net.Sockets;
using Dapper;
using Microsoft.Extensions.Caching.Memory;

namespace Butcem.Api.Infrastructure;

/// <summary>
/// Mağaza ağları (ButcemApp.MagazaAglari): merkezin her mağazaya verdiği IP aralığı. Terminaller VPN ile doğrudan bağlıdır;
/// sunucunun gördüğü IP hangi aralıktaysa terminal o mağazadadır. En az bir aralık tanımlıysa kontrol açıktır:
///   - el terminalinden (X-Cihaz: terminal) ya da mağaza kullanıcısıyla giriş yalnız tanımlı ağlardan yapılabilir,
///   - mağaza kullanıcısının deposu ağın mağazasıyla aynı olmalı (deposu boşsa ağın mağazası kullanılır),
///   - oturum açıkken cihaz başka ağa geçerse istekler reddedilir, terminal yeniden giriş ister.
/// Aralık yazımı: 192.168.1.XX, 192.168.1.*, 192.168.1., 192.168.1.0/24, 192.168.1.10-192.168.1.50 ya da tek IP.
/// Depo 0 merkez demektir (deposuz; yalnız merkez / admin kullanıcıları girebilir).
/// </summary>
public static class MagazaAglari
{
    public sealed record Ag(int DepoNo, string Aralik, string? Aciklama);
    private sealed record Cozulmus(int DepoNo, uint Bas, uint Bit);

    private const string OnbellekAnahtari = "magaza_aglari";

    public static void Unut(IMemoryCache onbellek) => onbellek.Remove(OnbellekAnahtari);

    public static List<Ag> Liste(Db db)
    {
        using var conn = db.App();
        return conn.Query<Ag>("SELECT DepoNo, Aralik, Aciklama FROM MagazaAglari ORDER BY DepoNo, Aralik").ToList();
    }

    private static List<Cozulmus> Yukle(Db db, IMemoryCache onbellek) =>
        onbellek.GetOrCreate(OnbellekAnahtari, e =>
        {
            e.AbsoluteExpirationRelativeToNow = TimeSpan.FromSeconds(30);
            return Liste(db).Select(a => Coz(a.Aralik) is { } r ? new Cozulmus(a.DepoNo, r.Bas, r.Bit) : null).OfType<Cozulmus>().ToList();
        })!;

    /// <summary>Kontrol açık mı ve bu IP hangi mağazanın ağında (yoksa null). Dar aralık genişten önce gelir.</summary>
    public static (bool Acik, int? Depo) Bul(Db db, IMemoryCache onbellek, IPAddress? ip)
    {
        var liste = Yukle(db, onbellek);
        if (liste.Count == 0) return (false, null);
        if (Sayi(ip) is not { } n) return (true, null);
        var x = liste.Where(a => a.Bas <= n && n <= a.Bit).OrderBy(a => a.Bit - a.Bas).FirstOrDefault();
        return (true, x?.DepoNo);
    }

    public static string Yazi(IPAddress? ip) => ip is null ? "" : ip.IsIPv4MappedToIPv6 ? ip.MapToIPv4().ToString() : ip.ToString();

    private static uint? Sayi(IPAddress? ip)
    {
        if (ip is null) return null;
        if (ip.IsIPv4MappedToIPv6) ip = ip.MapToIPv4();
        if (IPAddress.IsLoopback(ip)) ip = IPAddress.Loopback;
        if (ip.AddressFamily != AddressFamily.InterNetwork) return null;
        var b = ip.GetAddressBytes();
        return (uint)b[0] << 24 | (uint)b[1] << 16 | (uint)b[2] << 8 | b[3];
    }

    /// <summary>Aralık yazısını başlangıç / bitiş adresine çevirir; anlaşılmazsa null.</summary>
    public static (uint Bas, uint Bit)? Coz(string? yazi)
    {
        var s = (yazi ?? "").Trim().ToUpperInvariant().Replace(" ", "");
        if (s.Length == 0) return null;
        var tire = s.IndexOf('-');
        if (tire > 0)
        {
            var a = Sayi(IPAddress.TryParse(s[..tire], out var i1) ? i1 : null);
            var b = Sayi(IPAddress.TryParse(s[(tire + 1)..], out var i2) ? i2 : null);
            return a is { } x && b is { } y && x <= y ? (x, y) : null;
        }
        var bolu = s.IndexOf('/');
        if (bolu > 0)
        {
            if (Sayi(IPAddress.TryParse(s[..bolu], out var ip) ? ip : null) is not { } n || !int.TryParse(s[(bolu + 1)..], out var uz) || uz is < 8 or > 32)
                return null;
            var maske = uz == 32 ? uint.MaxValue : ~(uint.MaxValue >> uz);
            return (n & maske, (n & maske) | ~maske);
        }
        // Joker: 192.168.1.XX, 192.168.1.*, 192.168.1.  (sondaki eksik ya da joker parçalar 0-255)
        var p = s.TrimEnd('.').Split('.');
        if (p.Length is < 1 or > 4) return null;
        uint bas = 0, bit = 0;
        var joker = false;
        for (var i = 0; i < 4; i++)
        {
            var parca = i < p.Length ? p[i] : "*";
            if (parca is "*" or "X" or "XX" or "XXX" or "") joker = true;
            else if (joker || !byte.TryParse(parca, out _)) return null;
            var v = joker ? 0u : uint.Parse(parca);
            bas = bas << 8 | v;
            bit = bit << 8 | (joker ? 255u : v);
        }
        return (bas, bit);
    }
}
