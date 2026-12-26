using System.Globalization;
using SkiaSharp;

namespace Butcem.Api.Features;

/// <summary>
/// Toptan alış iade irsaliyesinin basılı hâli (malla birlikte tedarikçiye verilir). Mağaza bilgisayarındaki yazdırma
/// programına A4 sayfa resimleri (200 dpi PNG, zip) olarak gider; A4 etiket işleriyle aynı kuyruk.
/// Onaylanmışsa Mikro numarası ve merkezin onayladığı miktar / fiyat, değilse terminalde girilen değerler yazılır.
/// </summary>
public static class IadeBelgesi
{
    private static readonly CultureInfo Tr = new("tr-TR");
    private static readonly Lazy<(SKTypeface Normal, SKTypeface Kalin)> Yazitipi = new(() =>
    {
        var klasor = Path.Combine(AppContext.BaseDirectory, "Fonts");
        return (SKTypeface.FromFile(Path.Combine(klasor, "DejaVuSans.ttf")), SKTypeface.FromFile(Path.Combine(klasor, "DejaVuSans-Bold.ttf")));
    });

    public sealed record Satir(string Barkod, string Ad, string Birim, decimal Miktar, decimal Fiyat);

    public static List<Satir> Satirlar(AlisIrsaliyeTalepleri.Detay d, Func<string, string> barkod) =>
        d.Satirlar.Select(s => new Satir(barkod(s.StokKodu), s.UrunAdi.Trim(), s.Birim,
                                         s.OnayMiktar ?? s.Miktar, s.OnayFiyat ?? s.BirimFiyat))
                  .Where(s => s.Miktar > 0).ToList();

    public static List<byte[]> Sayfalar(AlisIrsaliyeTalepleri.Ozet t, List<Satir> satirlar, string firma)
    {
        const float G = 595, Y = 842, Kenar = 36, Dpi = 200;   // punto (1/72 inç) ölçüsünde çizilir, 200 dpi'a büyütülür
        int pg = (int)(210 / 25.4 * Dpi), py = (int)(297 / 25.4 * Dpi);
        var (normal, kalin) = Yazitipi.Value;
        using var yazi = new SKPaint { Typeface = normal, TextSize = 9.5f, IsAntialias = true, Color = SKColors.Black };
        using var kalinYazi = new SKPaint { Typeface = kalin, TextSize = 9.5f, IsAntialias = true, Color = SKColors.Black };
        using var buyuk = new SKPaint { Typeface = kalin, TextSize = 17, IsAntialias = true, Color = SKColors.Black };
        using var cizgi = new SKPaint { Color = new SKColor(0x99, 0x99, 0x99), StrokeWidth = 0.5f, IsStroke = true };
        // Sütunlar: sıra, barkod, ürün, miktar (sağa), birim, fiyat (sağa), tutar (sağa)
        float[] x = [Kenar, Kenar + 22, Kenar + 112, G - Kenar - 175, G - Kenar - 170, G - Kenar - 72, G - Kenar];
        var onayli = t.Durum == "onaylandi";
        var no = onayli ? $"{t.MikroSeri} {t.MikroSira}" : $"AIT {t.Id}";
        var sayfalar = new List<byte[]>();
        var toplam = satirlar.Sum(s => Math.Round(s.Miktar * s.Fiyat, 2));
        var adetToplam = satirlar.Sum(s => s.Miktar);

        var i = 0;
        var sayfaNo = 0;
        var sayfaSayisi = 1;
        // Sayfa sayısı: ilk sayfada ~44, sonrakilerde ~52 satır.
        for (var kalan = satirlar.Count - 44; kalan > 0; kalan -= 52) sayfaSayisi++;
        do
        {
            sayfaNo++;
            using var bmp = new SKBitmap(pg, py, SKColorType.Gray8, SKAlphaType.Opaque);
            using (var c = new SKCanvas(bmp))
            {
                c.Clear(SKColors.White);
                c.Scale(pg / G);
                float y = Kenar + 14;
                if (sayfaNo == 1)
                {
                    c.DrawText(firma, Kenar, y, buyuk);
                    var b = "ALIŞ İADE İRSALİYESİ";
                    c.DrawText(b, G - Kenar - buyuk.MeasureText(b), y, buyuk);
                    y += 18;
                    var n = onayli ? $"No {no}" : $"No {no} · merkez onayı bekliyor";
                    c.DrawText(n, G - Kenar - yazi.MeasureText(n), y, yazi);
                    y += 20;
                    (string, string)[] bilgi =
                    [
                        ("Tedarikçi", $"{t.CariAd} ({t.CariKod})"),
                        ("Gönderen mağaza", $"{t.Depo} · {t.DepoAdi}"),
                        ("Tarih", t.Tarih.ToString("dd.MM.yyyy")),
                        ("Belge no", string.IsNullOrWhiteSpace(t.BelgeNo) ? "—" : t.BelgeNo),
                        ("Hazırlayan", t.Olusturan),
                    ];
                    foreach (var (k, v) in bilgi)
                    {
                        c.DrawText(k, Kenar, y, kalinYazi);
                        c.DrawText(Sigdir(v, yazi, G - 2 * Kenar - 100), Kenar + 100, y, yazi);
                        y += 14;
                    }
                    y += 10;
                }
                else
                {
                    c.DrawText($"Alış iade irsaliyesi {no} · {t.CariAd}", Kenar, y, kalinYazi);
                    y += 22;
                }
                Sag(c, $"Sayfa {sayfaNo} / {sayfaSayisi}", G - Kenar, Y - Kenar + 10, yazi);

                c.DrawText("#", x[0], y, kalinYazi);
                c.DrawText("Barkod", x[1], y, kalinYazi);
                c.DrawText("Ürün", x[2], y, kalinYazi);
                Sag(c, "Miktar", x[3], y, kalinYazi);
                c.DrawText("Birim", x[4], y, kalinYazi);
                Sag(c, "Birim fiyat", x[5], y, kalinYazi);
                Sag(c, "Tutar", x[6], y, kalinYazi);
                y += 5;
                c.DrawLine(Kenar, y, G - Kenar, y, cizgi);
                y += 12;

                var son = Y - Kenar - (sayfaNo == sayfaSayisi ? 110 : 20);
                while (i < satirlar.Count && y < son)
                {
                    var s = satirlar[i++];
                    c.DrawText(i.ToString(), x[0], y, yazi);
                    c.DrawText(s.Barkod, x[1], y, yazi);
                    c.DrawText(Sigdir(s.Ad, yazi, x[3] - x[2] - 40), x[2], y, yazi);
                    Sag(c, s.Miktar.ToString("0.###", Tr), x[3], y, kalinYazi);
                    c.DrawText(s.Birim, x[4], y, yazi);
                    Sag(c, s.Fiyat.ToString("N2", Tr), x[5], y, yazi);
                    Sag(c, Math.Round(s.Miktar * s.Fiyat, 2).ToString("N2", Tr), x[6], y, yazi);
                    y += 4;
                    c.DrawLine(Kenar, y, G - Kenar, y, cizgi);
                    y += 11;
                }
                if (i >= satirlar.Count)
                {
                    y += 6;
                    c.DrawText($"{satirlar.Count} kalem · {adetToplam.ToString("0.###", Tr)} birim", Kenar, y, kalinYazi);
                    Sag(c, $"Toplam {toplam.ToString("N2", Tr)} TL (KDV hariç)", G - Kenar, y, kalinYazi);
                    y += 40;
                    var w = (G - 2 * Kenar) / 2;
                    c.DrawText("Teslim eden (mağaza)", Kenar, y, kalinYazi);
                    c.DrawText("Teslim alan (tedarikçi)", Kenar + w + 10, y, kalinYazi);
                    y += 40;
                    c.DrawLine(Kenar, y, Kenar + w - 20, y, cizgi);
                    c.DrawLine(Kenar + w + 10, y, G - Kenar, y, cizgi);
                    y += 11;
                    c.DrawText("Ad soyad / imza", Kenar, y, yazi);
                    c.DrawText("Ad soyad / imza", Kenar + w + 10, y, yazi);
                }
            }
            using var img = SKImage.FromBitmap(bmp);
            using var veri = img.Encode(SKEncodedImageFormat.Png, 100);
            sayfalar.Add(veri.ToArray());
        } while (i < satirlar.Count);
        return sayfalar;
    }

    private static void Sag(SKCanvas c, string m, float sag, float y, SKPaint p) => c.DrawText(m, sag - p.MeasureText(m), y, p);

    private static string Sigdir(string metin, SKPaint p, float genislik)
    {
        if (p.MeasureText(metin) <= genislik) return metin;
        while (metin.Length > 1 && p.MeasureText(metin + "…") > genislik) metin = metin[..^1];
        return metin + "…";
    }
}
