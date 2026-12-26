/*
  Uygulamanın kendi veritabanı. Mikro ve Orion veritabanlarına HİÇBİR tablo eklenmez;
  kullanıcılar, yazıcılar, etiket kuyruğu ve işlem logu burada tutulur.

  Kurulum: SQL Server Management Studio'da Mikro'nun bulunduğu sunucuda bir kez çalıştırın.
*/
SET QUOTED_IDENTIFIER ON;
SET ANSI_NULLS ON;
GO
IF DB_ID(N'ButcemApp') IS NULL
    CREATE DATABASE ButcemApp;
GO
USE ButcemApp;
SET QUOTED_IDENTIFIER ON;
GO

IF OBJECT_ID(N'dbo.Kullanicilar') IS NULL
CREATE TABLE dbo.Kullanicilar (
    Id            int IDENTITY(1,1) PRIMARY KEY,
    KullaniciAdi  nvarchar(50)  NOT NULL UNIQUE,
    SifreHash     nvarchar(100) NOT NULL,          -- BCrypt
    AdSoyad       nvarchar(100) NOT NULL,
    Rol           nvarchar(20)  NOT NULL CHECK (Rol IN (N'admin', N'merkez', N'magaza')),
    DepoNo        int NULL,                         -- mağaza kullanıcısının deposu (Mikro dep_no)
    Aktif         bit NOT NULL DEFAULT 1,
    OlusturmaZamani datetime2 NOT NULL DEFAULT SYSDATETIME(),
    SonGiris      datetime2 NULL
);
GO
/* v0.3: ekran yetkileri, virgülle ayrılmış (ciro,satis_raporu,cari_ekstre,cek_raporu,cek_giris,cek_cikis,
   alis_fatura,satis_fatura,sevk,fiyat_degisikligi,etiket,siparis,sayim,sayim_onay). NULL: eski varsayılan (merkez: hepsi, mağaza: sevk + etiket). Admin her şeye yetkili. */
IF COL_LENGTH(N'dbo.Kullanicilar', N'Yetkiler') IS NULL
    ALTER TABLE dbo.Kullanicilar ADD Yetkiler nvarchar(400) NULL;
GO

/* Mağaza bilgisayarına kurulan yazdırma ajanları. Her ajan kendi anahtarıyla bağlanır. */
IF OBJECT_ID(N'dbo.YazdirmaAjanlari') IS NULL
CREATE TABLE dbo.YazdirmaAjanlari (
    Id          int IDENTITY(1,1) PRIMARY KEY,
    Ad          nvarchar(50) NOT NULL UNIQUE,      -- örn. TEPE-PC
    DepoNo      int NOT NULL,
    AnahtarHash nvarchar(100) NOT NULL,            -- BCrypt
    Aktif       bit NOT NULL DEFAULT 1,
    SonGorulme  datetime2 NULL
);
GO

IF OBJECT_ID(N'dbo.Yazicilar') IS NULL
CREATE TABLE dbo.Yazicilar (
    Id               int IDENTITY(1,1) PRIMARY KEY,
    AjanId           int NOT NULL REFERENCES dbo.YazdirmaAjanlari(Id),
    Ad               nvarchar(50)  NOT NULL,       -- ekranda görünen ad, örn. "Raf yazıcısı"
    WindowsYaziciAdi nvarchar(200) NOT NULL,       -- Windows'taki yazıcı adı
    Tur              nvarchar(10)  NOT NULL CHECK (Tur IN (N'etiket', N'a4')),
    Dil              nvarchar(10)  NOT NULL CHECK (Dil IN (N'TSPL', N'EPL', N'PDF')),
    Aktif            bit NOT NULL DEFAULT 1
);
GO

/* Yazdırma kuyruğu. API iş üretir, ajan alır ve basar. */
IF OBJECT_ID(N'dbo.EtiketIsleri') IS NULL
CREATE TABLE dbo.EtiketIsleri (
    Id              bigint IDENTITY(1,1) PRIMARY KEY,
    YaziciId        int NOT NULL REFERENCES dbo.Yazicilar(Id),
    Sablon          nvarchar(20) NOT NULL,          -- raf, manav, a4
    Adet            int NOT NULL,
    Icerik          varbinary(max) NOT NULL,         -- yazıcıya gidecek ham veri (TSPL/EPL) ya da PDF
    Durum           tinyint NOT NULL DEFAULT 0,      -- 0 bekliyor, 1 ajana verildi, 2 basıldı, 3 hata
    Hata            nvarchar(500) NULL,
    OlusturanId     int NOT NULL REFERENCES dbo.Kullanicilar(Id),
    OlusturmaZamani datetime2 NOT NULL DEFAULT SYSDATETIME(),
    AlinmaZamani    datetime2 NULL,
    BitisZamani     datetime2 NULL
);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'IX_EtiketIsleri_Bekleyen')
    CREATE INDEX IX_EtiketIsleri_Bekleyen ON dbo.EtiketIsleri (YaziciId, Durum) WHERE Durum IN (0, 1);
GO

IF OBJECT_ID(N'dbo.IslemLog') IS NULL
CREATE TABLE dbo.IslemLog (
    Id          bigint IDENTITY(1,1) PRIMARY KEY,
    KullaniciId int NULL,
    Islem       nvarchar(50)  NOT NULL,             -- giris, etiket, sevk, cek_giris ...
    Detay       nvarchar(max) NULL,                 -- JSON
    Zaman       datetime2 NOT NULL DEFAULT SYSDATETIME()
);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'IX_IslemLog_Zaman')
    CREATE INDEX IX_IslemLog_Zaman ON dbo.IslemLog (Zaman);
GO

/* v0.5: sipariş gönderimleri ve tedarikçi / depo iletişim bilgileri (Mikro cari kartına yazılmaz). */
IF OBJECT_ID(N'dbo.SiparisGonderimleri') IS NULL
CREATE TABLE dbo.SiparisGonderimleri (
    Id          bigint IDENTITY(1,1) PRIMARY KEY,
    Tur         nvarchar(10)  NOT NULL,             -- tedarikci, depo
    Seri        nvarchar(20)  NOT NULL,
    Sira        int           NOT NULL,
    Kanal       nvarchar(10)  NOT NULL,             -- eposta, whatsapp
    Alici       nvarchar(200) NOT NULL,
    KullaniciId int NULL,
    Zaman       datetime2 NOT NULL DEFAULT SYSDATETIME()
);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'IX_SiparisGonderimleri_Zaman')
    CREATE INDEX IX_SiparisGonderimleri_Zaman ON dbo.SiparisGonderimleri (Zaman);
GO
IF OBJECT_ID(N'dbo.TedarikciIletisim') IS NULL
CREATE TABLE dbo.TedarikciIletisim (
    Anahtar          nvarchar(30) PRIMARY KEY,      -- cari kodu ya da DEPO:<no>
    Eposta           nvarchar(200) NULL,
    Telefon          nvarchar(20)  NULL,
    GuncellemeZamani datetime2 NOT NULL DEFAULT SYSDATETIME()
);
GO

/* v0.6: stok sayımı. Terminalden / bilgisayardan okutulan sayımlar onaylanana kadar burada birikir. */
IF OBJECT_ID(N'dbo.Sayimlar') IS NULL
CREATE TABLE dbo.Sayimlar (
    Id              int IDENTITY(1,1) PRIMARY KEY,
    DepoNo          int NOT NULL,
    Tarih           date NOT NULL,                  -- Mikro'daki sayım tarihi; stok bu günün sonu itibarıyla eşitlenir
    Aciklama        nvarchar(200) NULL,
    Durum           tinyint NOT NULL DEFAULT 0,     -- 0 sayılıyor, 1 onay bekliyor, 2 onaylandı, 3 iptal, 4 işleniyor
    OlusturanId     int NULL,
    OlusturmaZamani datetime2 NOT NULL DEFAULT SYSDATETIME(),
    GonderenId      int NULL,
    GonderimZamani  datetime2 NULL,
    OnaylayanId     int NULL,
    OnayZamani      datetime2 NULL,
    MikroEvrakNo    int NULL,                       -- SAYIM_SONUCLARI.sym_evrakno
    GirisFisi       nvarchar(30) NULL,              -- örn. SYMG 7
    CikisFisi       nvarchar(30) NULL
);
GO
IF OBJECT_ID(N'dbo.SayimSatirlari') IS NULL
CREATE TABLE dbo.SayimSatirlari (
    SayimId         int NOT NULL REFERENCES dbo.Sayimlar(Id),
    StokKodu        nvarchar(50) NOT NULL,
    Barkod          nvarchar(100) NOT NULL,
    UrunAdi         nvarchar(100) NOT NULL,
    Birim           nvarchar(20) NOT NULL,
    TerminalMiktar  decimal(18,3) NOT NULL,         -- okutulanların toplamı
    Miktar          decimal(18,3) NOT NULL,         -- geçerli sayılan (merkez düzeltmişse düzeltilmiş)
    SonOkutanId     int NULL,
    SonOkutmaZamani datetime2 NOT NULL DEFAULT SYSDATETIME(),
    DuzeltenId      int NULL,
    DuzeltmeZamani  datetime2 NULL,
    SistemStok      decimal(18,3) NULL,             -- onay anında Mikro stoğu
    Fark            decimal(18,3) NULL,
    BirimMaliyet    decimal(18,6) NULL,
    PRIMARY KEY (SayimId, StokKodu)
);
GO
IF OBJECT_ID(N'dbo.SayimGirisleri') IS NULL
CREATE TABLE dbo.SayimGirisleri (
    Id          bigint IDENTITY(1,1) PRIMARY KEY,
    SayimId     int NOT NULL,
    StokKodu    nvarchar(50) NOT NULL,
    Miktar      decimal(18,3) NOT NULL,
    KullaniciId int NULL,
    Islem       nvarchar(10) NOT NULL,             -- okut, duzelt, cikar
    IstemciId   uniqueidentifier NULL,             -- terminalin okutma kimliği (çevrimdışı tekrar gönderimde çift sayılmasın)
    Zaman       datetime2 NOT NULL DEFAULT SYSDATETIME()
);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'UX_SayimGirisleri_Istemci')
    CREATE UNIQUE INDEX UX_SayimGirisleri_Istemci ON dbo.SayimGirisleri (IstemciId) WHERE IstemciId IS NOT NULL;
GO

/* v0.7: terminal çevrimdışıyken biriktirip sonra gönderdiği işlemler (sevk, etiket). Aynı işlem iki kez gelirse
   ikinci kez yapılmaz, ilk sonucun aynısı döner. Sonuc NULL: işleniyor. */
IF OBJECT_ID(N'dbo.IstemciIslemleri') IS NULL
CREATE TABLE dbo.IstemciIslemleri (
    IstemciId   uniqueidentifier NOT NULL PRIMARY KEY,
    Islem       nvarchar(20) NOT NULL,             -- sevk, etiket
    KullaniciId int NULL,
    Sonuc       nvarchar(max) NULL,                -- JSON
    Zaman       datetime2 NOT NULL DEFAULT SYSDATETIME(),
    BitisZamani datetime2 NULL
);
GO

/* v0.7: panelden düzenlenen etiket tasarımları. Kayıt yoksa programın içindeki raf ve manav tasarımı kullanılır. */
IF OBJECT_ID(N'dbo.EtiketSablonlari') IS NULL
CREATE TABLE dbo.EtiketSablonlari (
    Kod              nvarchar(20) NOT NULL PRIMARY KEY,   -- EtiketIsleri.Sablon
    Ad               nvarchar(60) NOT NULL,
    Tasarim          nvarchar(max) NOT NULL,              -- JSON: ölçü ve öğeler (mm)
    Aktif            bit NOT NULL DEFAULT 1,              -- pasif tasarım terminalde ve basım ekranında görünmez
    Sira             int NOT NULL DEFAULT 0,
    GuncelleyenId    int NULL,
    GuncellemeZamani datetime2 NOT NULL DEFAULT SYSDATETIME()
);
GO

/* v0.10: onaylı sipariş. Mağaza (terminal) talep verir, sipariş onay yetkisi olan kişi miktarları düzeltip onaylar;
   onayda Mikro'ya sipariş evrakı yazılır (satırdaki Seri / Sira). */
IF OBJECT_ID(N'dbo.SiparisTalepleri') IS NULL
CREATE TABLE dbo.SiparisTalepleri (
    Id          int IDENTITY(1,1) PRIMARY KEY,
    Tur         nvarchar(10) NOT NULL,             -- planli, plansiz
    Depo        int NOT NULL,
    Aciklama    nvarchar(200) NULL,
    Durum       nvarchar(12) NOT NULL DEFAULT N'bekliyor',   -- bekliyor, onaylandi, reddedildi
    OlusturanId int NULL,
    Zaman       datetime2 NOT NULL DEFAULT SYSDATETIME(),
    OnaylayanId int NULL,
    OnayZamani  datetime2 NULL,
    RedSebebi   nvarchar(200) NULL
);
GO
IF OBJECT_ID(N'dbo.SiparisTalepSatirlari') IS NULL
CREATE TABLE dbo.SiparisTalepSatirlari (
    Id            int IDENTITY(1,1) PRIMARY KEY,
    TalepId       int NOT NULL REFERENCES dbo.SiparisTalepleri(Id),
    StokKodu      nvarchar(25) NOT NULL,
    UrunAdi       nvarchar(127) NOT NULL,
    Birim         nvarchar(10) NOT NULL DEFAULT N'',
    KaynakTur     nvarchar(10) NOT NULL,           -- tedarikci, depo
    KaynakKod     nvarchar(25) NOT NULL,           -- cari kodu ya da depo no; boş: patron seçecek
    KaynakAd      nvarchar(127) NULL,
    Oneri         decimal(18,3) NULL,              -- planlı siparişte önerilen miktar
    IstenenMiktar decimal(18,3) NOT NULL,
    OnayMiktar    decimal(18,3) NULL,              -- patronun miktarı (0: çıkarıldı)
    BirimFiyat    decimal(18,4) NULL,              -- tedarikçide son alış (KDV hariç)
    Seri          nvarchar(20) NULL,               -- Mikro'ya yazılan sipariş
    Sira          int NULL
);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'IX_SiparisTalepSatirlari_Talep')
    CREATE INDEX IX_SiparisTalepSatirlari_Talep ON dbo.SiparisTalepSatirlari (TalepId);
GO

/* İlk yönetici. Şifre: Butcem2026!  — ilk girişten sonra değiştirin. */
IF NOT EXISTS (SELECT 1 FROM dbo.Kullanicilar WHERE KullaniciAdi = N'admin')
INSERT INTO dbo.Kullanicilar (KullaniciAdi, SifreHash, AdSoyad, Rol)
VALUES (N'admin', N'$2a$11$bcjM6fVQwvnkKBOaBA8VtOYb8Hz0ty2yXqqdRkBMSlL8z59bx7GT6', N'Yönetici', N'admin');
GO

/* v0.13: cariye ödeme talebi. Mağaza (terminal) ödemeyi bildirir, ödeme onay yetkisi olan kişi tutarı / kasayı düzeltip
   onaylar; onayda Mikro'ya kasa ödeme fişi (nakit) ya da tediye makbuzu (havale) yazılır (MikroEvrakTip / MikroSira). */
IF OBJECT_ID(N'dbo.OdemeTalepleri') IS NULL
CREATE TABLE dbo.OdemeTalepleri (
    Id            int IDENTITY(1,1) PRIMARY KEY,
    Depo          int NOT NULL,
    CariKod       nvarchar(25) NOT NULL,
    CariAd        nvarchar(127) NOT NULL DEFAULT N'',
    Sekil         nvarchar(10) NOT NULL,             -- nakit, havale
    Tutar         decimal(18,2) NOT NULL,
    Aciklama      nvarchar(200) NULL,
    Durum         nvarchar(12) NOT NULL DEFAULT N'bekliyor',   -- bekliyor, onaylandi, reddedildi
    OlusturanId   int NULL,
    Zaman         datetime2 NOT NULL DEFAULT SYSDATETIME(),
    OnaylayanId   int NULL,
    OnayZamani    datetime2 NULL,
    RedSebebi     nvarchar(200) NULL,
    OnayTutar     decimal(18,2) NULL,
    HesapKod      nvarchar(25) NULL,                 -- nakitte kasa, havalede banka kodu
    MikroEvrakTip int NULL,
    MikroSira     int NULL
);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'IX_OdemeTalepleri_Durum')
    CREATE INDEX IX_OdemeTalepleri_Durum ON dbo.OdemeTalepleri (Durum, Depo);
GO

/* v0.14: kontrollü sayım. Merkez ürün listesi hazırlayıp mağazalara atar; her mağaza için bir sayım açılır (AtamaId).
   Kontrollü sayımda yalnız atanan ürünler okutulur, hepsine sayı girilmeden (yoksa 0) gönderilemez; onayda yalnız bu ürünler eşitlenir. */
IF OBJECT_ID(N'dbo.SayimAtamalari') IS NULL
CREATE TABLE dbo.SayimAtamalari (
    Id          int IDENTITY(1,1) PRIMARY KEY,
    Ad          nvarchar(100) NOT NULL,
    Tarih       date NOT NULL,
    OlusturanId int NULL,
    Zaman       datetime2 NOT NULL DEFAULT SYSDATETIME()
);
GO
IF OBJECT_ID(N'dbo.SayimAtamaUrunleri') IS NULL
CREATE TABLE dbo.SayimAtamaUrunleri (
    AtamaId   int NOT NULL REFERENCES dbo.SayimAtamalari(Id),
    StokKodu  nvarchar(50) NOT NULL,
    Barkod    nvarchar(100) NOT NULL,
    UrunAdi   nvarchar(100) NOT NULL,
    Birim     nvarchar(20) NOT NULL,
    PRIMARY KEY (AtamaId, StokKodu)
);
GO
IF COL_LENGTH(N'dbo.Sayimlar', N'AtamaId') IS NULL
    ALTER TABLE dbo.Sayimlar ADD AtamaId int NULL;
GO

/* v0.15: toptan alış irsaliyesi talebi (terminal). Planlı: tedarikçiye verilen siparişe karşı mal kabul; plansız: serbest.
   Merkez onaylayınca Mikro'ya toptan alış irsaliyesi yazılır (planlıda satırlar siparişe bağlanır). */
IF OBJECT_ID(N'dbo.AlisIrsaliyeTalepleri') IS NULL
CREATE TABLE dbo.AlisIrsaliyeTalepleri (
    Id          int IDENTITY(1,1) PRIMARY KEY,
    Tur         nvarchar(10) NOT NULL,                -- planli, plansiz
    Depo        int NOT NULL,
    CariKod     nvarchar(25) NOT NULL,
    CariAd      nvarchar(127) NOT NULL DEFAULT N'',
    BelgeNo     nvarchar(50) NULL,
    BelgeTarih  date NULL,
    Tarih       date NOT NULL,
    Siparisler  nvarchar(400) NULL,                   -- planlı: "SERI|SIRA;SERI|SIRA"
    Durum       nvarchar(12) NOT NULL DEFAULT N'bekliyor',   -- bekliyor, yaziliyor, onaylandi, reddedildi
    OlusturanId int NULL,
    Zaman       datetime2 NOT NULL DEFAULT SYSDATETIME(),
    OnaylayanId int NULL,
    OnayZamani  datetime2 NULL,
    RedSebebi   nvarchar(200) NULL,
    MikroSeri   nvarchar(20) NULL,
    MikroSira   int NULL
);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'IX_AlisIrsaliyeTalepleri_Durum')
    CREATE INDEX IX_AlisIrsaliyeTalepleri_Durum ON dbo.AlisIrsaliyeTalepleri (Durum, Depo);
GO
IF OBJECT_ID(N'dbo.AlisIrsaliyeTalepSatirlari') IS NULL
CREATE TABLE dbo.AlisIrsaliyeTalepSatirlari (
    TalepId    int NOT NULL REFERENCES dbo.AlisIrsaliyeTalepleri(Id),
    SatirNo    int NOT NULL,
    StokKodu   nvarchar(50) NOT NULL,
    UrunAdi    nvarchar(127) NOT NULL,
    Birim      nvarchar(20) NOT NULL,
    Miktar     decimal(18,3) NOT NULL,
    BirimFiyat decimal(18,4) NOT NULL,
    OnayMiktar decimal(18,3) NULL,
    OnayFiyat  decimal(18,4) NULL,
    PRIMARY KEY (TalepId, SatirNo)
);
GO

-- Depolar arası sevk: gönderen depo sevki yola çıkarır (Mikro'ya yazılmaz); alan depo malı okutup teslim alır.
-- Gelen = gönderilen ise teslimde Mikro'ya depolar arası sevk fişi yazılır; fark varsa sevk merkezin onayına düşer.
IF OBJECT_ID(N'dbo.SevkTalepleri') IS NULL
CREATE TABLE dbo.SevkTalepleri (
    Id           int IDENTITY(1,1) PRIMARY KEY,
    CikisDepo    int NOT NULL,
    GirisDepo    int NOT NULL,
    Tarih        date NOT NULL,                       -- gönderim günü
    Durum        nvarchar(12) NOT NULL DEFAULT N'yolda',   -- yolda, fark, yaziliyor, islendi, iptal
    OlusturanId  int NULL,
    Zaman        datetime2 NOT NULL DEFAULT SYSDATETIME(),
    TeslimAlanId int NULL,
    TeslimZamani datetime2 NULL,
    OnaylayanId  int NULL,
    OnayZamani   datetime2 NULL,
    Aciklama     nvarchar(200) NULL,                  -- geri çekme / red sebebi
    MikroSeri    nvarchar(20) NULL,
    MikroSira    int NULL
);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'IX_SevkTalepleri_Durum')
    CREATE INDEX IX_SevkTalepleri_Durum ON dbo.SevkTalepleri (Durum, GirisDepo, CikisDepo);
GO
IF OBJECT_ID(N'dbo.SevkTalepSatirlari') IS NULL
CREATE TABLE dbo.SevkTalepSatirlari (
    TalepId     int NOT NULL REFERENCES dbo.SevkTalepleri(Id),
    SatirNo     int NOT NULL,
    StokKodu    nvarchar(50) NOT NULL,
    UrunAdi     nvarchar(127) NOT NULL,
    Birim       nvarchar(20) NOT NULL,
    Miktar      decimal(18,3) NOT NULL,               -- gönderilen (sevkte olmayıp gelen üründe 0)
    GelenMiktar decimal(18,3) NULL,                   -- alan deponun okuttuğu
    OnayMiktar  decimal(18,3) NULL,                   -- Mikro'ya yazılan
    PRIMARY KEY (TalepId, SatirNo)
);
GO

-- Mağaza ağları: terminal girişte IP'sinden mağazası bulunur; tanımlı değilse giriş yapılamaz (en az bir satır varsa).
-- DepoNo 0 = merkez. Aralik: 192.168.1.XX, 192.168.1.0/24, 192.168.1.10-192.168.1.50 ya da tek IP.
IF OBJECT_ID(N'dbo.MagazaAglari') IS NULL
CREATE TABLE dbo.MagazaAglari (
    Id       int IDENTITY(1,1) PRIMARY KEY,
    DepoNo   int NOT NULL,
    Aralik   nvarchar(60) NOT NULL,
    Aciklama nvarchar(100) NULL
);
GO

-- El terminali eşleştirme: cihaz ilk bağlandığında 'bekliyor' kaydolur, merkez panelden onaylar ya da engeller.
-- En az bir cihaz onaylıysa yalnız onaylı cihazdan terminal girişi yapılır.
IF OBJECT_ID(N'dbo.Cihazlar') IS NULL
CREATE TABLE dbo.Cihazlar (
    Id           int IDENTITY(1,1) PRIMARY KEY,
    CihazId      nvarchar(64) NOT NULL UNIQUE,         -- uygulamanın ürettiği kimlik
    Kod          nvarchar(9) NOT NULL,                 -- ekranda görünen eşleştirme kodu (1234-5678)
    Model        nvarchar(100) NOT NULL DEFAULT N'',
    Ad           nvarchar(60) NULL,                    -- merkezin verdiği ad (SOLAK-T1)
    Durum        nvarchar(10) NOT NULL DEFAULT N'bekliyor',   -- bekliyor, onayli, engelli
    IlkGorulme   datetime2 NOT NULL DEFAULT SYSDATETIME(),
    SonGorulme   datetime2 NULL,
    SonIp        nvarchar(45) NULL,
    SonKullanici nvarchar(50) NULL,
    OnaylayanId  int NULL,
    OnayZamani   datetime2 NULL
);
GO

-- v0.16.2: alış irsaliyesi ayrı yetki oldu. Alış faturası yetkisi olanlara bir kez alış irsaliyesi de eklenir
-- (sonra panelden alış faturası kaldırılabilir). SemaSurumleri'ne yazılır ki betik tekrar çalışınca yeniden eklemesin.
IF OBJECT_ID(N'dbo.SemaSurumleri') IS NULL
    CREATE TABLE dbo.SemaSurumleri (Ad nvarchar(50) PRIMARY KEY, Zaman datetime2 NOT NULL DEFAULT SYSDATETIME());
GO
IF NOT EXISTS (SELECT 1 FROM dbo.SemaSurumleri WHERE Ad = N'alis_irsaliye_yetkisi')
BEGIN
    UPDATE dbo.Kullanicilar SET Yetkiler = Yetkiler + N',alis_irsaliye'
    WHERE Yetkiler IS NOT NULL AND N',' + Yetkiler + N',' LIKE N'%,alis_fatura,%' AND N',' + Yetkiler + N',' NOT LIKE N'%,alis_irsaliye,%';
    INSERT INTO dbo.SemaSurumleri (Ad) VALUES (N'alis_irsaliye_yetkisi');
END
GO

-- Sipariş: ürünün koli içi adedi (Mikro stok kartında koli birimi tanımlı değil). Panelde sipariş ekranında girilir.
IF OBJECT_ID(N'dbo.UrunKoliIci') IS NULL
CREATE TABLE dbo.UrunKoliIci (
    StokKodu    nvarchar(50) NOT NULL PRIMARY KEY,
    KoliIci     decimal(18,3) NOT NULL,
    KullaniciId int NULL,
    Zaman       datetime2 NOT NULL DEFAULT SYSDATETIME()
);
GO

/* v0.16.19: cari ödeme listesi (panel takvimi). Planlanan ödeme; "Öde" denince Mikro'ya yazılır (havale: tediye, nakit: kasa
   ödeme fişi, çek: firma çeki çıkış bordrosu). Kredi kartı ve Mikro'da olmayan (serbest yazılan) satırlar Mikro'ya yazılmaz. */
IF OBJECT_ID(N'dbo.CariOdemeleri') IS NULL
CREATE TABLE dbo.CariOdemeleri (
    Id           int IDENTITY(1,1) PRIMARY KEY,
    Tarih        date NOT NULL,
    CariKod      nvarchar(25) NULL,                    -- NULL: serbest yazılan, Mikro'da olmayan
    CariAd       nvarchar(127) NOT NULL,
    Sekil        nvarchar(10) NOT NULL,                -- nakit, havale, kart, cek
    Tutar        decimal(18,2) NOT NULL,
    HesapKod     nvarchar(25) NULL,                    -- nakit: kasa, havale / çek: banka
    CekVade      date NULL,
    CekNo        nvarchar(25) NULL,
    Aciklama     nvarchar(200) NOT NULL DEFAULT N'',
    Durum        nvarchar(12) NOT NULL DEFAULT N'plan', -- plan, yaziliyor, odendi
    MikroEvrakTip int NULL,
    MikroSira    int NULL,
    OlusturanId  int NULL,
    Zaman        datetime2 NOT NULL DEFAULT SYSDATETIME(),
    OdeyenId     int NULL,
    OdemeZamani  datetime2 NULL
);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'IX_CariOdemeleri_Tarih')
    CREATE INDEX IX_CariOdemeleri_Tarih ON dbo.CariOdemeleri (Tarih);
GO
/* v0.16.22: tekrarlanan ödemeler (her hafta / iki haftada bir / her ay): aynı seriden üretilen satırlar SeriId ile bağlıdır. */
IF COL_LENGTH(N'dbo.CariOdemeleri', N'SeriId') IS NULL
    ALTER TABLE dbo.CariOdemeleri ADD SeriId int NULL, Tekrar nvarchar(10) NULL;
GO
