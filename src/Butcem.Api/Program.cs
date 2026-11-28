using System.Text.Json.Serialization;
using Butcem.Api.Etiket;
using Butcem.Api.Features;
using Butcem.Api.Infrastructure;
using Microsoft.AspNetCore.Authentication.JwtBearer;

// Servis olarak çalışırken çalışma klasörü System32 olur; ayarlar ve wwwroot exe'nin yanından okunur.
var builder = WebApplication.CreateBuilder(new WebApplicationOptions
{
    Args = args,
    ContentRootPath = Microsoft.Extensions.Hosting.WindowsServices.WindowsServiceHelpers.IsWindowsService()
        ? AppContext.BaseDirectory : null,
});

// Windows'ta servis olarak çalışabilir (sc create ...); konsoldan da çalışır.
builder.Host.UseWindowsService(o => o.ServiceName = "ButcemApi");

var jwt = builder.Configuration.GetSection("Jwt").Get<JwtAyarlari>()
          ?? throw new InvalidOperationException("Jwt ayarları eksik (appsettings.json).");
if (jwt.Anahtar.Length < 32) throw new InvalidOperationException("Jwt:Anahtar en az 32 karakter olmalı.");

builder.Services.AddSingleton(jwt);
builder.Services.AddSingleton<TokenServisi>();
builder.Services.AddSingleton<Db>();
builder.Services.AddSingleton<IslemLogu>();
builder.Services.AddSingleton<EtiketCizici>();
builder.Services.AddSingleton<MikroYazici>();
builder.Services.AddMemoryCache();
// Terminalin indirdiği ürün listesi gibi büyük JSON cevapları sıkıştırılır (istemci isterse).
builder.Services.AddResponseCompression(o => o.EnableForHttps = true);
builder.Services.AddSingleton<KullaniciYukleyici>();

builder.Services.AddAuthentication(JwtBearerDefaults.AuthenticationScheme)
    .AddJwtBearer(o =>
    {
        o.TokenValidationParameters = TokenServisi.Dogrulama(jwt);
        o.Events = new JwtBearerEvents
        {
            OnTokenValidated = ctx => ctx.HttpContext.RequestServices.GetRequiredService<KullaniciYukleyici>().Dogrula(ctx),
        };
    });
// Ekran yetkileri uç noktalarda RequireYetki(...) ile verilir (Yetkiler sınıfı).
builder.Services.AddAuthorizationBuilder()
    .AddPolicy(Roller.Admin, p => p.RequireRole(Roller.Admin))
    .AddPolicy(Roller.Herkes, p => p.RequireAuthenticatedUser());

builder.Services.ConfigureHttpJsonOptions(o =>
    o.SerializerOptions.Converters.Add(new JsonStringEnumConverter()));
builder.Services.AddProblemDetails();
builder.Services.AddEndpointsApiExplorer();
builder.Services.AddSwaggerGen();

var app = builder.Build();

app.UseExceptionHandler();
app.UseResponseCompression();
// İş kuralı hataları (kilitli depo, bulunamayan ürün, yazma kapalı...) kullanıcıya 400 ve mesajla döner.
app.Use(async (ctx, next) =>
{
    try { await next(ctx); }
    catch (IslemHatasi ex) when (!ctx.Response.HasStarted)
    {
        ctx.Response.StatusCode = StatusCodes.Status400BadRequest;
        await ctx.Response.WriteAsJsonAsync(new { hata = ex.Message });
    }
    // Yükseltmede SQL betiği çalıştırılmadıysa yeni tablolar yoktur: genel hata yerine ne yapılacağını söyle.
    catch (Microsoft.Data.SqlClient.SqlException ex) when (ex.Number == 208 && !ctx.Response.HasStarted)
    {
        app.Logger.LogError(ex, "Eksik tablo");
        ctx.Response.StatusCode = StatusCodes.Status500InternalServerError;
        await ctx.Response.WriteAsJsonAsync(new { hata = $"Veritabanında tablo eksik ({ex.Message}). Sunucuda sql/01_butcem_app.sql dosyasını bir kez çalıştırın." });
    }
});
app.UseSwagger();
app.UseSwaggerUI();
app.UseDefaultFiles();
app.UseStaticFiles();   // wwwroot: web dashboard
app.UseAuthentication();
app.UseAuthorization();

app.MapGet("/api/saglik", (Db db) =>
{
    var durum = new Dictionary<string, string>();
    void Dene(string ad, Func<System.Data.IDbConnection> ac)
    {
        try { using var c = ac(); durum[ad] = "ok"; }
        catch (Exception ex) { durum[ad] = ex.Message; }
    }
    Dene("mikro", db.Mikro);
    Dene("app", db.App);
    foreach (var k in db.OrionKaynaklari) Dene($"orion:{k.Ad}", () => db.Orion(k));
    return Results.Ok(durum);
}).AllowAnonymous();

// Panel, evrak ekranlarında "yazma kapalı" uyarısını göstermek için.
app.MapGet("/api/yazma/durum", (MikroYazici y) => Results.Ok(new { acik = y.Acik }))
   .RequireAuthorization(Roller.Herkes).WithTags("Yönetim");

Kullanicilar.Map(app);
SatisRaporu.Map(app);
Karlilik.Map(app);
GunlukCiro.Map(app);
AnaSayfa.Map(app);
CariEkstre.Map(app);
CekRaporu.Map(app);
Stok.Map(app);
EtiketBaskisi.Map(app);
EtiketTasarimlari.Map(app);
DepoSevk.Map(app);
CekIslemleri.Map(app);
KasaIslemleri.Map(app);
PersonelFoyu.Map(app);
Faturalar.Map(app);
FiyatDegisikligi.Map(app);
Siparisler.Map(app);
SiparisTalepleri.Map(app);
OdemeTalepleri.Map(app);
AlisIrsaliyeTalepleri.Map(app);
Fotograflar.Map(app);
Sayim.Map(app);

app.MapFallbackToFile("index.html");

app.Run();

public partial class Program;
