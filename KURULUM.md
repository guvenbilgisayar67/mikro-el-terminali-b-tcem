# Bütçem: kurulum kılavuzu

Bu paket üç parçadan oluşur:

| Parça | Nereye kurulur | Ne yapar |
|---|---|---|
| **ButcemApi** (API + web paneli) | Mikro'nun çalıştığı sunucu (ya da VPN'den Mikro'ya erişen bir Windows makine) | Satış raporu, günün cirosu, cari ekstre, çek raporu, etiket kuyruğu, kullanıcılar |
| **ButcemYazdirma** (yazdırma programı) | Her mağazada, etiket ve A4 yazıcıların USB ile bağlı olduğu bilgisayar | Sunucudaki etiket işlerini alır ve USB yazıcıya basar |
| **ButcemTerminal.apk** | iData T1 Pro el terminalleri | Kutucuklu menü: alış / satış evrakı, sevk, fiyat sorgu, etiket, sayım |

Mikro'ya **yalnızca okuma** yetkisiyle bağlanılır. API, Mikro ve Orion veritabanlarına hiçbir şey yazmaz; kendi
verisini (kullanıcılar, yazıcılar, etiket kuyruğu, işlem kaydı) ayrı bir `ButcemApp` veritabanında tutar.

---

## 1. Sunucu: veritabanı

SQL Server Management Studio ile Mikro'nun bulunduğu SQL Server'a `sa` (ya da sysadmin) olarak bağlanın.

1. `sql/01_butcem_app.sql` dosyasını çalıştırın. `ButcemApp` veritabanını ve tabloları oluşturur, ilk yönetici
   kullanıcıyı ekler: kullanıcı adı **admin**, şifre **Butcem2026!** (ilk girişte değiştirin).
2. `sql/02_sql_kullanicilari.sql` dosyasını açın, iki şifreyi değiştirin, çalıştırın. Bu betik:
   - `butcem_api` girişini oluşturur: Mikro'da yalnızca okuma (yazma açıkça yasaklanır), `ButcemApp`'te okuma/yazma.
   - `butcem_okuma` girişini oluşturur: Orion'da yalnızca okuma.
   - Mikro veritabanının adı `MikroDB_V16_BUTCEM2024` değilse betikteki `USE` satırını düzeltin.

## 2. Sunucu: API ve web paneli

1. `ButcemApi` klasörünü sunucuya kopyalayın, örneğin `C:\Butcem\Api`.
2. `appsettings.json` dosyasını düzenleyin:
   - `ConnectionStrings:Mikro` ve `ConnectionStrings:App`: sunucu adı (`BUTCEMSVR\SQLEXPRESS` yerine kendi
     sunucunuz), `butcem_api` şifresi.
   - `Orion:Kaynaklar`: Orion veritabanının bağlantısı, `butcem_okuma` şifresi. Şube Orion veritabanları
     (ORIONSOLAK, ORION@HATIP, ORIONAKTAS) merkezden daha güncelse, her biri için listeye bir satır daha
     eklenebilir; aynı Z raporu iki kaynakta varsa bir kez sayılır.
   - `Jwt:Anahtar`: en az 32 karakterlik rastgele bir metin yazın (örneğin PowerShell'de
     `[Convert]::ToBase64String((1..48 | % {Get-Random -Max 256}))`). Bu anahtar giriş jetonlarını imzalar,
     kimseyle paylaşmayın.
   - `Etiket`: raf etiketi ölçüsü (varsayılan 100 x 39 mm). Etiket yazıcıda yan dönmüş çıkıyorsa
     `Dondur90: true` yapın. `EskiFiyatGoster` ve `YerliUretimLogosu` Orion tasarımındaki gizli alanlardır;
     isterseniz `true` yapın (yerli üretim logosu Mikro'da menşei TÜRKİYE olan ürünlerde çıkar).
3. Önce elle deneyin: `C:\Butcem\Api\Butcem.Api.exe` çalıştırın, tarayıcıda `http://localhost:5080/api/saglik`
   açın. Üç satırın da `"ok"` olması gerekir.
4. Windows hizmeti olarak kurun (yönetici komut isteminde):

   ```
   sc create ButcemApi binPath= "C:\Butcem\Api\Butcem.Api.exe" start= auto
   sc start ButcemApi
   netsh advfirewall firewall add rule name="ButcemApi" dir=in action=allow protocol=TCP localport=5080
   ```

5. Panel: `http://SUNUCU-IP:5080` (mağazalardan VPN üzerinden aynı adres). `admin` ile girin,
   **Yönetim** sayfasından kendi şifrenizi ve kullanıcıları oluşturun:
   - **Yönetici**: her şey.
   - **Merkez**: raporlar, etiket, çek giriş/çıkış, fatura ve irsaliye, sevk.
   - **Mağaza / el terminali**: etiket, stok sorgusu ve yalnızca kendi deposundan depolar arası sevk.

### 2a. Mikro'ya evrak yazma (sevk, çek, irsaliye, fatura)

Yazma varsayılan olarak **kapalıdır**; kapalıyken ekranlar açılır ama Kaydet "yazma kapalı" der.
Açmak için:

1. `sql\03_yazma_kullanicisi.sql` dosyasındaki şifreyi değiştirip sysadmin ile çalıştırın. `butcem_yazma`
   girişi yalnızca evrak tablolarına **ekleme** yapabilir; güncelleme yalnızca çek kartının yerini/pozisyonunu
   ve irsaliyenin fatura bağlantısını değiştirebilir; silme yetkisi yoktur.
2. `appsettings.json`:
   - `ConnectionStrings:MikroYazma`: `butcem_yazma` ve şifresi.
   - `Yazma:MikroKullaniciNo`: kayıtlarda "oluşturan" olarak görünecek Mikro kullanıcı numarası. Mikro'da
     "BUTCEM" adlı bir kullanıcı açıp onun numarasını yazmanızı öneririm; böylece hangi evrakın panelden
     geldiği Mikro'da da görünür.
   - `Yazma:DepoSerileri`: depoya göre evrak serisi (sevk ve alış irsaliyesi). Hazır değerler sizin
     verinizden alındı: 1 TEPE, 2 SOLAK, 3 A.DEPO, 4 HATIP, 5 boş.
   - `Yazma:CekKasasi`: müşteri çeklerinin durduğu kasa (`ÇEK KASASI`).
   - `Yazma:SatisEBelge`: `true` ise satış faturası Mikro'daki gibi e-belge kaydıyla açılır ve Mikro'nun
     e-fatura / e-arşiv ekranından gönderilir. `false` ise e-belge kaydı açılmaz. Varsayılan `true`.
   - `Yazma:KdvOranlari` (isteğe bağlı): KDV göstergesine göre oran. Boşsa 1:%0, 2:%1, 3:%8, 4:%18, 6:%10,
     7:%20 kullanılır (verinizden doğrulandı).
   - Son olarak `Yazma:Acik: true`.
3. Önce **kopya veritabanında** deneyin: `ConnectionStrings:Mikro` ve `MikroYazma` kopyayı göstersin, birkaç
   evrak girip Mikro'da açın. Sonra canlıya çevirin.

Ne yazılır (Mikro'nun kendi evraklarıyla alan alan karşılaştırıldı):

| Ekran | Mikro'daki karşılığı | Tablolar |
|---|---|---|
| Depolar arası sevk | Depolar arası sevk fişi (evrak tipi 2) | STOK_HAREKETLERI |
| Çek girişi | Müşteri çeki giriş bordrosu (4), ÇEK KASASI'nda portföy | CARI_HESAP_HAREKETLERI, ODEME_EMIRLERI |
| Çek çıkışı | Çek çıkış bordrosu (67): müşteri çeki ciro, ya da kendi çekimiz | CARI_HESAP_HAREKETLERI, ODEME_EMIRLERI |
| Alış irsaliyesi | Alış irsaliyesi (13) | STOK_HAREKETLERI |
| Alış faturası (doğrudan, Mikro 062205) | Giriş faturası (3) + alış faturası (0), aynı sıra no; aynı tedarikçide aynı fatura no reddedilir | STOK_HAREKETLERI, CARI_HESAP_HAREKETLERI |
| Kasa tahsilat / ödeme fişi (Mikro 051100 / 051200) | Evrak tipi 2 / 65; satır başına bir cari satırı, karşı hesap cari, kasa ya da masraf | CARI_HESAP_HAREKETLERI |
| Kasadan bankaya yatırma (Mikro 072520) | Evrak tipi 8; banka borç, kasa çıkış | CARI_HESAP_HAREKETLERI |
| Tediye makbuzu, havale (Mikro 042210) | Evrak tipi 64, cinsi 20; firma havale emri (FH-…) | CARI_HESAP_HAREKETLERI, ODEME_EMIRLERI |
| Bekleyen irsaliyeler | İrsaliyeden alış faturası (0) | CARI_HESAP_HAREKETLERI (+ irsaliyeye bağlantı) |
| Satış faturası | Satış faturası (4 / 63) | STOK_HAREKETLERI, CARI_HESAP_HAREKETLERI, E_FATURA_ISLEMLERI |
| Fiyat değişikliği | Fiyat değişiklik fişi, 1 numaralı satış fiyatı, tüm depolar | STOK_FIYAT_DEGISIKLIKLERI, STOK_SATIS_FIYAT_LISTELERI (+ STOKLAR değişti zamanı) |
| Sipariş (tedarikçiye) | Verilen sipariş (satınalma siparişi), seri mağazanın serisi | SIPARISLER |
| Sipariş (depoya) | Depolar arası sipariş | DEPOLAR_ARASI_SIPARISLER |
| Sayım onayı | Sayım sonuçları + sayım giriş (SYMG) / çıkış (SYMC) fişleri | SAYIM_SONUCLARI, STOK_HAREKETLERI |

Kontroller: deponun Mikro'daki kilit tarihine ve ileri tarihe evrak girilmez; portföyde olmayan çek ciro
edilmez; faturası girilmiş irsaliye tekrar faturalaşmaz; aynı anda Mikro'dan aynı numara alınırsa numara
yeniden alınır. Her kayıt `IslemLog` tablosuna kim/ne zaman/ne ile yazılır.

İrsaliye ve faturada her satıra 5 iskonto girilebilir. Mikro'daki gibi zincirlemedir: ikinci iskonto,
birincisi düşüldükten kalan tutara uygulanır (ör. 901,44 TL'ye %15 + %2 + %6 = 135,22 + 15,32 + 45,05).

v0.3'ten yükseltirken fiyat değişikliği, v0.4'ten yükseltirken sipariş ve sayım için `sql/03_yazma_kullanicisi.sql`
dosyasını bir kez daha çalıştırın (yalnız yeni tablo yetkilerini ekler). Sipariş için `sql/01_butcem_app.sql`
de bir kez daha çalıştırılmalı (gönderim kaydı, tedarikçi iletişim ve sayım tablolarını ekler).
v0.6'dan yükseltirken yalnız `sql/01_butcem_app.sql` bir kez daha çalıştırılır (etiket tasarımları ve terminalin
bekleyen işlemleri için iki tablo ekler); Mikro tarafında yeni yetki gerekmez.
v0.7'den v0.8'e yükseltirken SQL çalıştırılmaz; yalnız `ButcemApi` klasörü değiştirilir (kendi `appsettings.json`
dosyanızı koruyun). Karlılık analizini görecek merkez kullanıcılarına Yönetim'den *Karlılık analizi* yetkisi verin.
v0.8'den v0.9'a yükseltirken de SQL çalıştırılmaz; yalnız `ButcemApi` klasörü değiştirilir (kendi `appsettings.json`
dosyanızı koruyun). v0.9 ile gelenler: doğrudan alış faturası ve alış faturaları yönetimi (*Fatura ve irsaliye*),
*Kasa ve ödemeler* (kasa tahsilat / ödeme fişi, kasadan bankaya yatırma, havale ile tediye makbuzu, kasa hareket föyü),
*Personel föyü* ve Mikro'daki listeyle aynı *Mikro hızlı erişim* sayfası. Kasa ekranları için Yönetim'den *Kasa*,
tediye için *Tediye* yetkisi verin; personel föyü *Cari ekstre* yetkisiyle görünür. Canlıda her evrak türünden ilk
kaydı girdikten sonra Mikro'da açıp kontrol edin.
v0.9.1 (yalnız `ButcemApi` değişir, SQL yok): el terminali 0.6.0 ile birlikte gelir. Fatura ve irsaliye kayıtları
terminalden tekrar gönderilse de Mikro'ya bir kez yazılır.
v0.10 (el terminali 0.7.0): **onaylı sipariş**. `sql/01_butcem_app.sql` bir kez daha çalıştırılır (sipariş talebi için
iki tablo ekler). Mağaza personeline Yönetim'den *Sipariş talebi*, patrona *Sipariş talebi onayı* yetkisi verin.
Terminalde **Siparişler** kutusu: *Planlı sipariş* (satışa göre öneri listesi gelir, miktarlar düzeltilir; her ürün
son geldiği tedarikçiye / depoya), *Plansız sipariş* (tedarikçi ya da depo seçilir, ürünler okutulur) ve *Verilen
siparişler* (durumu: onay bekliyor / onaylandı / reddedildi). Talepler Mikro'ya hemen yazılmaz; panelde **Sipariş
onayı** sayfasında patron miktarları artırıp azaltır (0: çıkar), ürün ekler, kaynağı bilinmeyen ürüne tedarikçi seçer ve
**Onayla ve Mikro'ya aktar** der. Her tedarikçi ve depo için ayrı Mikro siparişi oluşur (belge no `TALEP-<no>`); e-posta /
WhatsApp gönderimi Sipariş sayfasındaki "Verilen siparişler" sekmesinden yapılır. Panelin Sipariş sayfasındaki
doğrudan kayıt (*Sipariş* yetkisi) aynen çalışır.
v0.11 (el terminali 0.8.0, SQL yok): **evrak fotoğrafları**. Terminalde alış faturası, toptan alış irsaliyesi, satış
faturası ve depolar arası sevk ekranlarında **📷 Fotoğraf ekle** vardır. Fotoğraf evrakla birlikte gönderilir (bağlantı
yoksa cihazda bekler), Mikro'ya aktarılmaz ve veritabanına yazılmaz: sunucuda `ButcemApi` klasörünün yanındaki
`ButcemFotograflari` klasörüne `tür\seri_sıra\` altında JPEG olarak kaydedilir (yaklaşık 200-400 KB). Başka bir
klasör / disk için `appsettings.json` içinde `"Fotograflar": { "Klasor": "D:\\ButcemFotograflari" }` yazın. Panelde
**Evrak fotoğrafları** sayfasından tür, tarih ve evrak sıra no ile bakılır. Bu klasörü yedeklemeye ekleyin.

v0.12 (el terminali 0.9.0, SQL yok): **sipariş ürün ekranı ve Beklet**. Planlı / plansız siparişte ürün okutulunca
tam ekran açılır; bilgiler renkli kutulardadır: **depo stokları** (mavi: bu mağaza, merkez depo, diğer mağazalar),
**öneri** (yeşil), **son giriş** (mor: tarih, alış / sevk, miktar, kimden), **son çıkış** (turuncu: satış ya da başka
depoya sevk; altında *son girişten beri kaç adet çıktığı*, iadeler hariç), **son iade** (kırmızı; son giriş / çıkış
tarihini etkilemez). Miktar en altta yazılır. Merkez depo `appsettings.json` içinde `"Siparis": { "MerkezDepo": 3 }`
ile belirtilir (A.DEPO = 3). **⏸ Beklet** yarım siparişi cihazda saklar; başka işe geçip sonra ekrandaki
"Bekletilen siparişler"e dokunarak kaldığınız yerden devam edersiniz. Sipariş ekranından çıkarken de "Beklet ve çık"
seçilebilir. Panelde sipariş satırlarında son girişin miktarı ve son girişten beri çıkan da görünür.

v0.12.1 (el terminali 0.9.1, SQL yok): **sevk ürün ekranı**. Depolar arası sevkte ürün okutulunca tam ekran açılır:
sevkin yönü (çıkış ➜ giriş), stok adı, barkod, **kendi stoğum** (mor; yazılan miktara göre "sevkten sonra kalacak"),
**gidecek deponun son girişi** (turuncu; bu ürünü en son hangi tarihte, kaç adet, sevkle mi faturayla mı aldığı; son
giriş sevkse altında son faturalı alışı) ve **depo stokları** (mavi; gidecek depo vurgulu). Kendi stoğundan fazla
yazılırsa uyarır, Ekle'ye ikinci basışta yine de ekler. Bağlantı yoksa ürün cihazdaki listeden gelir ve yalnız miktar sorulur.

v0.13 (el terminali 0.10.0): **terminalden cariye ödeme, patron onayıyla**. `sql/01_butcem_app.sql` bir kez daha
çalıştırılır (OdemeTalepleri tablosunu ekler). Yönetim'den mağaza personeline *Cariye ödeme talebi*, patrona *Ödeme talebi
onayı* yetkisi verin. Terminalde **Ödeme** kutusu: *Ödeme yap* (cari, nakit / havale, tutar, açıklama, isteğe bağlı makbuz
fotoğrafı; cari bakiyesi terminalde görünmez) ve *Verilen ödemeler* (onay bekliyor / onaylandı / reddedildi). Ödeme Mikro'ya
hemen yazılmaz; panelde **Ödeme onayı** sayfasında patron tutarı, şekli ve kasayı / bankayı değiştirip **Onayla → Mikro** der:
nakit ödeme **kasa ödeme fişi** (evrak tipi 65; cari borç, kasadan çıkış), havale **tediye makbuzu** (havale emriyle) olarak
panelin kasa işlemleriyle aynı yapıda yazılır (belge no `ODEME-<no>`). Mağazanın kasası onay ekranında otomatik seçilsin
diye `appsettings.json` içinde `"Odeme": { "DepoKasalari": { "4": "HATIP kasa kodu", ... } }` doldurun. Makbuz
fotoğrafları `ButcemFotograflari\odeme\ODM_<no>\` altına kaydedilir.

Sevk maliyeti ürünün son alış fiyatıdır (iskontolar düşülmüş). Mikro bazı sevklerde farklı bir maliyet
önerebiliyor; bu yalnız maliyet raporunu etkiler, stok miktarını ve cariyi etkilemez.

### 2b. Kullanıcılar ve yetkiler

Kullanıcılar panelde **Yönetim → Kullanıcılar** bölümünden açılır (Mikro kullanıcıları değildir). Üç tip vardır:

| Tip | Ne yapar |
|---|---|
| Yönetici | Her ekranı kullanır, kullanıcı ve yazıcı ekler. |
| Merkez personeli | Yalnız işaretlenen ekranları kullanır, tüm depoları görür. |
| Mağaza personeli | Yalnız işaretlenen ekranları kullanır, yalnız kendi deposunu görür ve yalnız kendi deposuna evrak girer. |

Yetkiler ekran ekran işaretlenir: Günün cirosu, Satış raporu, Karlılık analizi, Cari ekstre, Çek raporu, Çek girişi, Çek çıkışı,
Alış irsaliyesi ve faturası, Satış faturası, Depolar arası sevk, Fiyat değişikliği, Etiket basma, Etiket tasarımı,
Sipariş, Sayım yapma, Sayım düzeltme ve onay. Örneğin yalnız alış faturası
girecek muhasebe personeli için tip **Merkez personeli**, yetki yalnız **Alış irsaliyesi ve faturası** seçilir.
Bu kişi menüde yalnız "Fatura ve irsaliye" ekranını, içinde de yalnız alış sekmelerini görür. Evrakta cari
seçebilmesi için ayrıca cari ekstre yetkisi gerekmez.

- Yetki sunucuda her istekte kontrol edilir; menüden gizlemek yalnız görünüş içindir.
- Değişiklik kullanıcıya en geç 30 saniyede yansır, yeniden giriş gerekmez. Pasife alınan kullanıcının açık
  oturumu hemen kapanır.
- Günün cirosu tüm mağazaları gösterdiği için mağaza personeline verilemez.
- Stok/fiyat sorgusu (terminalde barkod okutma) her kullanıcıya açıktır.
- v0.2'den yükseltirken `sql/01_butcem_app.sql` dosyasını bir kez daha çalıştırın (yalnız `Yetkiler` sütununu
  ekler). Eski kullanıcılar eski haklarıyla devam eder: merkez kullanıcıları her ekrana, mağaza kullanıcıları
  sevk ve etikete yetkilidir. İstediğiniz zaman Yönetim'den daraltabilirsiniz.

### 2c. Sipariş ve gönderim

**Sipariş** ekranında iki yol var:

- **Otomatik öneri:** mağaza seçilir, "son kaç günün satışı" (varsayılan 28) ve "kaç günlük sipariş" (varsayılan 7)
  yazılır. Her ürün için: günlük satış × gün − depodaki stok − açık siparişler, en yakın tam sayıya yuvarlanır.
  Satış, Satış raporundaki tanımla aynıdır (iadeler düşülür). Mikro'da stoğu eksi görünen ürünlerde stok sıfır
  sayılır. Açık sipariş olarak son 30 gündeki, kapatılmamış ve tamamı gelmemiş siparişler düşülür.
  Ürünler **kime sipariş verileceğine göre** gruplanır: ürün mağazaya en son alışla geldiyse o tedarikçiye,
  depolar arası sevkle geldiyse o depoya. Mağazaya hiç girişi yoksa Mikro stok kartındaki satıcı cari kullanılır;
  o da boşsa "Kaynağı bilinmeyen" grubunda tedarikçi siz seçersiniz. Pasif ve Mikro'da "sipariş dursun" işaretli
  ürünler önerilmez.
- **Elle sipariş:** tedarikçi ya da depo seçilir, ürünler barkodla eklenir. Eklenen ürünün satış, stok ve öneri
  bilgisi yine gösterilir.

Miktarlar değiştirilebilir. "Siparişi Mikro'ya kaydet" Mikro'da sipariş evrakı açar (Mikro'dan irsaliye girerken
siparişi çağırabilirsiniz). Tedarikçi siparişinde fiyat olarak son alış fiyatı yazılır; gönderilen belgede fiyat yoktur.

**Gönderim** ("Verilen siparişler ve gönderim" sekmesi; Mikro'dan girilen siparişler de burada görünür):

- **E-posta:** sipariş PDF ekiyle gider. `appsettings.json` içinde `Eposta` bölümü doldurulmalı:
  `Sunucu`, `Port`, `Ssl`, `Kullanici`, `Sifre`, `Gonderen`, `GonderenAd`. Gmail için `smtp.gmail.com`, 587,
  `Ssl: true` ve Google hesabında oluşturulan "uygulama şifresi" kullanılır. `Firma:Ad` belgenin başlığında görünür.
- **WhatsApp:** sipariş metni kullanıcının telefonundaki ya da bilgisayarındaki WhatsApp'ta hazır açılır, gönder
  tuşuna kişi kendisi basar (WhatsApp'ın ücretsiz yolu budur; otomatik gönderim için WhatsApp Business API
  aboneliği gerekir). PDF'i isterseniz "PDF indir" ile ayrıca ekleyebilirsiniz.
- E-posta ve telefon önce Mikro cari kartından gelir; ekranda değiştirilen adres bir sonraki siparişte hatırlanır
  (Bütçem'in kendi veritabanında tutulur, Mikro'ya yazılmaz). Her gönderim kim / ne zaman / nereye diye kaydedilir.

Mağaza personeline sipariş yetkisi verilirse yalnız kendi deposunun siparişini görür ve verir.

### 2c-2. Planlı / plansız toptan alış irsaliyesi (v0.15, terminal 0.12.0)

Terminalde Alış kutusunda iki irsaliye seçeneği vardır. İkisi de **Mikro'ya doğrudan yazılmaz**, merkezin onayına düşer.

- **Planlı toptan alış irsaliyesi:** tedarikçi ve depo seçilince bu tedarikçiye verilmiş açık siparişler (Mikro'da
  verilen sipariş, sip_tip 1, kapatılmamış, kalanı olan) listelenir. Gelen mal hangi siparişe aitse işaretlenir
  (birden fazla olabilir), tedarikçinin irsaliye no'su yazılır. Mal kabul ekranında her ürün için sipariş kalanı,
  gelen ve fark renkli görünür (yeşil tam, turuncu eksik, kırmızı fazla, mor siparişte yok). Siparişte olmayan ürün
  sorulup eklenir. Fiyat siparişteki birim fiyattır (siparişte fiyat yoksa son alış fiyatı).
- **Plansız toptan alış irsaliyesi:** eski irsaliye ekranı; siparişe bağlı değildir, fiyat son alış fiyatıyla gelir.
- **Onaydaki irsaliyelerim:** gönderilenlerin durumu (onay bekliyor / Mikro'ya işlendi ve numarası / reddedildi).

Panelde **Alış irsaliyesi onayı** (yetki: *Alış irsaliyesi onayı*): irsaliye açılır, gelen miktar ve fiyat
düzeltilebilir (0 yapılan satır yazılmaz). Planlıda sipariş / önceden gelen / gelen / fark ve "siparişte olup
gelmeyenler" listesi görünür. **Onayla, Mikro'ya işle** denince mağazanın serisiyle toptan alış irsaliyesi
(STOK_HAREKETLERI, evrak tipi 13) yazılır. Planlıda Mikro'nun kendi yaptığı gibi (gerçek veriden doğrulandı):
satırın sth_sip_uid'i sipariş satırına bağlanır ve siparişin sip_teslim_miktar'ı gelen kadar artar; siparişten
fazla gelen kısım ve siparişte olmayan ürünler aynı irsaliyede bağsız satır olur; eksik gelen kısım siparişte açık
kalır (sipariş kapatılmaz, SIPARISLER_OZET'i Mikro'nun trigger'ı günceller). Aynı ürün seçili siparişlerin birden
fazla satırında varsa en eski siparişten başlayarak dağıtılır. Fotoğraflar `alis_irsaliyesi/AIT_<no>` klasörüne
gider. Güncellemede `sql/01_butcem_app.sql` yeniden çalıştırılmalı ve onaylayacak kişiye yeni yetki verilmeli.

### 2c-3. Depolar arası sevk: karşı depo teslim alır (v0.16, terminal 0.13.0)

Terminalde **Depolar arası sevk** kutusu alt menüye açılır: *Sevk gönder*, *Gelen sevkler (teslim al)*,
*Gönderdiğim sevkler*. Kutudaki rozet deponuza yolda olan sevk sayısıdır.

1. **Gönderen depo** ürünleri okutup "Sevki gönder (yola çıkar)" der. Mikro'ya **yazılmaz**, sevk "yolda" olur
   (numarası SVK ve sıra; fotoğraflar `sevk/SVK_<no>` klasörüne gider). Teslim alınmadıkça *Gönderdiğim sevkler*
   ekranından geri çekilebilir (Mikro'ya hiçbir şey yazılmaz).
2. **Alan depo** *Gelen sevkler*'den sevki açar, gelen malı okutur. Her ürünün gönderilen / gelen / fark miktarı
   renkli görünür (yeşil tam, turuncu eksik, kırmızı fazla, mor sevkte yok). Okutulanlar cihazda saklanır.
   "Teslim al" denince:
   - **fark yoksa** sevk fişi hemen Mikro'ya yazılır (STOK_HAREKETLERI, evrak tipi 2, cins 6; çıkış deposunun
     serisi, teslim günü tarihi),
   - **fark varsa** sevk panelde merkezin onayına düşer.
3. **Panel › Depolar arası sevk › Sevk takibi:** yoldaki sevkler ne kadar süredir yolda oldukları ile, farklı teslim
   alınanlar ve Mikro'ya işlenenler. Farklı teslimde (yetki: *Sevk fark onayı*) Mikro'ya yazılacak miktar seçilir
   (varsayılan gelen miktar; "Gönderilen miktarları yaz" düğmesi de var) ve onaylanır ya da sevk reddedilir.

Güncellemede `sql/01_butcem_app.sql` yeniden çalıştırılmalı ve fark onaylayacak kişiye yeni yetki verilmeli.

### 2c-4. Mağaza ağları: terminal girişte mağazayı IP'den bulur

Panel › Yönetim › **Mağaza ağları**: her mağazanın VPN ağını yazın (`192.168.1.XX`, `192.168.1.0/24`,
`192.168.1.10-192.168.1.50` ya da tek IP; merkez ağı için "Merkez"). En az bir ağ tanımlanınca:

- El terminali yalnız tanımlı ağlardan girebilir; giriş ekranında hangi mağazada olduğu yazar ("📍 SOLAK").
  Tanımsız ağda "Bu ağ tanımlı değil, giriş yapılamaz" yazar.
- Mağaza personeli kendi mağazasının ağı dışından (panel dahil) giremez. Kullanıcının mağazası
  "Cihazın ağından (IP) belirlensin" seçilirse aynı kullanıcı hangi mağazada girerse o mağaza olur.
- Merkez / yönetici kullanıcı terminalde mağaza ağındaysa o mağaza varsayılan gelir. Panel girişi (merkez /
  yönetici) kontrol edilmez.
- Terminal oturumu açıkken başka ağa geçerse oturum kapanır, yeniden giriş ister.

Önemli: sunucunun gördüğü IP, Yönetim sayfasında "Bu bilgisayarın sunucuya göründüğü IP" olarak yazar. VPN
cihazı tüm mağazaları tek IP'ye çeviriyorsa (NAT) mağazalar ayırt edilemez; VPN'de mağaza IP'leri olduğu gibi
geçmelidir. Ağ eklemeden önce bir terminalin giriş ekranındaki IP'yi kontrol edin.

### 2c-5. Cihaz eşleştirme (terminal 0.13.1)

Panel › Yönetim › **Cihazlar**. Terminal uygulaması ilk açıldığında cihaz burada "onay bekliyor" olarak çıkar,
terminalin giriş ekranında bir eşleştirme kodu (ör. 2528-8519) yazar. Kodu karşılaştırın, cihaza ad verin
(SOLAK-T1 gibi) ve **Onayla**'ya basın. İlk cihaz onaylandığı andan itibaren yalnız onaylı cihazlar terminal girişi
yapabilir: APK'yı kendi telefonuna kuran kişi Wi-Fi'ye bağlansa da giremez. Engellenen ya da onayı kaldırılan cihazın
oturumu en geç 30 saniyede kapanır. Eski terminal sürümleri (0.13.0 öncesi) kontrol açıkken giremez; önce tüm
terminallere yeni APK'yı kurup onaylayın. Uygulama silinip yeniden kurulursa cihaz yeniden onay ister.
Not: Kontrol el terminali uygulaması içindir. Panel (tarayıcı) girişinde mağaza personeli için ağ kontrolü
(2c-4) geçerlidir.

### 2c-6. Alış irsaliyesi ve alış faturası ayrı yetki (v0.16.2)

Yetkiler ikiye ayrıldı:
- **Alış irsaliyesi:** terminalde planlı / plansız toptan alış irsaliyesi ve "Onaydaki irsaliyelerim". Mikro'ya
  merkez onayıyla yazılır.
- **Alış faturası:** doğrudan alış faturası, bekleyen irsaliyeyi faturalaştırma, panelde Fatura ve irsaliye.

Güncellemede `sql/01_butcem_app.sql` alış faturası yetkisi olan herkese bir kez alış irsaliyesi yetkisini de ekler
(kimse işini kaybetmesin diye). Mağaza personelinin yalnız irsaliye girmesi için panelde Yönetim › Kullanıcılar'dan
**Alış faturası** işaretini kaldırın. Terminalde Alış menüsünde yalnız yetkili olunan kutular görünür.

### 2c-7. Tedarikçiye sipariş: mağaza seçimi, koli, haftalık / aylık satış (v0.16.3)

Panelde Sipariş › **Tedarikçiye sipariş** sekmesi (açılışta gelen sekme):

1. Tedarikçi seçilir, mağazalar işaretlenir (tek tek ya da "Hepsi"), "Ürünleri getir" denir. Yalnız o tedarikçinin
   ürünleri gelir: son bir yılda bu cariden alış faturası / irsaliyesiyle gelen ürünler ile stok kartında satıcısı bu cari
   olup son bir yılda hareketi olan ürünler. Pasif ve "sipariş durdur" işaretli ürünler gelmez.
2. Her mağaza için yan yana: stok (açık sipariş "yolda" olarak altında), haftalık satış (son 7 gün), aylık satış
   (son 30 gün, iadeler düşülür), öneri ve sipariş kutusu. Öneri: günlük satış × kaç günlük sipariş − stok − açık sipariş.
   Günlük satış, uzun dönem ortalaması ile son 7 günün ortalamasından büyük olanıdır. Rafta olmayan (stok 0 / eksi),
   yolda da olmayan ama son 30 günde satan ürüne en az 1 (koli içi varsa 1 koli) önerilir. Mikro'da irsaliye siparişe
   bağlanmadan girildiyse sipariş açık görünür; siparişten sonra o depoya o ürün için alış girmişse sipariş gelmiş sayılır
   (v0.16.5, eski ekranda da). Tedarikçi haftada bir geliyorsa "kaç günlük sipariş" 10-14 gün yazılması önerilir.
   **"Stoğu dikkate alma (yalnız satışa göre)"** işaretlenirse Mikro'daki stok düşülmez: öneri = günlük satış × gün − açık
   sipariş. Stoğu yanlış olan ürünler için (v0.16.6).
3. **Koli:** Mikro'da koli bilgisi tutulmadığı için (stok kartında 2./3. birim boş) koli içi Bütçem'in kendi
   veritabanında (`UrunKoliIci`) saklanır; ekranda bir kez yazılınca sonraki siparişlerde hatırlanır. Koli içi yazılan
   üründe sipariş koli olarak girilir, Mikro'ya **adet** yazılır (ör. 3 koli × 12 = 36 adet). PDF'te "Koli" sütununda
   "3 × 12" görünür.
4. **Excel'e aktar:** ekrandaki liste (filtreye göre) tüm mağaza sütunlarıyla CSV olarak iner, Excel doğrudan açar.
5. **Kaydet** / **Kaydet ve mail at:** her mağaza için ayrı sipariş evrakı açılır (mağazanın serisiyle: TEPE, SOLAK…).
   Bir mağazada hata olursa diğerleri yine kaydedilir, hata ekranda yazılır. "Kaydet ve mail at" tedarikçiye tek e-posta
   gönderir, her mağazanın siparişi ayrı PDF ektir; gönderim "Verilen siparişler" sekmesinde görünür.

E-posta için `appsettings.json` → `Eposta` bölümü (bütçemmarket posta sunucusunun bilgileri):

```json
"Eposta": { "Sunucu": "mail.ALANADI", "Port": 587, "Ssl": true,
            "Kullanici": "siparis@ALANADI", "Sifre": "…", "Gonderen": "siparis@ALANADI", "GonderenAd": "Bütçem Market" }
```

Port 465 (doğrudan SSL) .NET'in posta istemcisinde desteklenmez; sunucunuz 587 (STARTTLS) ya da 25 vermelidir.
Sunucu ve gönderen boşsa "Kaydet ve mail at" kapalı kalır, yalnız kaydedilir.

Eski ekran "Mağaza önerisi (tüm ürünler)" sekmesinde durur (tek mağaza, tüm ürünler, tedarikçiye göre gruplu).

### 2c-8. Terminalden alış faturası kaldırıldı (terminal 0.13.3)

El terminalinde Alış menüsünde artık "Alış faturası" ve "Bekleyen irsaliye → fatura" yok (v0.16.8). Mağaza yalnız planlı / plansız alış irsaliyesi girer.
İrsaliyeler merkez onayından geçerek Mikro'ya yazılır, fatura merkezde kesilir. Sunucu da el terminalinden gelen alış
faturası ve irsaliye faturalaştırma isteklerini reddeder; eski APK kalmış telefonlardan da fatura kesilemez.

### 2c-9. Toptan alış iade irsaliyesi (terminal 0.13.4, v0.16.9)

Terminalde Alış › **Toptan alış iade irsaliyesi**: tedarikçi seçilir, iade edilen ürünler okutulur, "Merkeze onaya gönder"
denir. Mikro'ya yazılmaz; panelde **Alış irsaliyesi onayı** ekranına "İade" olarak düşer (yetki: `alis_irsaliye`, onay:
`alis_irsaliye_onay`). Merkez miktar ve fiyatı düzeltip onaylayınca Mikro'ya toptan alış iade irsaliyesi yazılır:
STOK_HAREKETLERI çıkış (sth_tip 1), evrak tipi 1, iade işaretli, mağazanın serisiyle (TEPE, SOLAK…; gerçek veride TEPE 2602
ile aynı yapı). Faturası (alış iade faturası) Mikro'da merkezde kesilir.

**Yazdırma (terminal 0.13.5, v0.16.10; v0.16.11 fiyatsız):** iade gönderilince terminal "Mağazadaki yazıcıdan yazdırılsın mı?" diye sorar;
sonradan "Onaydaki irsaliyelerim" ekranındaki **🖨 Yazdır** düğmesiyle (ya da paneldeki iade detayından) tekrar basılır.
Belge A4'tür (tedarikçi, mağaza, barkod, ürün, miktar, teslim eden / alan imza alanı; fiyat yazmaz); onaylandıysa Mikro
numarası, onaylanmadıysa talep numarası yazar. Mağaza bilgisayarındaki **ButcemYazdirma** programı basar: o mağazaya
Yönetim › Yazıcılar'dan türü **a4**, dili **PDF** olan bir yazıcı tanımlı olmalı (etiket A4 yazıcısı ile aynı tanım).

Terminalde Mikro'ya onaysız yazan tek evrak satış faturasıdır; sevkte gelen = giden ise teslimde doğrudan yazılır
(fark varsa merkez onayı). Alış irsaliyeleri, iade, sipariş, ödeme ve sayım merkez onayından geçer.

### 2c-15. Cari ödeme listesi (v0.16.19)

**Önce sunucuda `sql/01_butcem_app.sql` bir kez daha çalıştırılmalı** (yeni CariOdemeleri tablosu; dosya tekrar çalıştırılabilir).

Evrak → **Cari ödeme listesi**: ayın tamamı haftalara bölünmüş gün kutuları. Bir güne "+ ekle" ile ödeme girilir: Mikro'dan cari
seçilince bir önceki ayın son günündeki bakiye gösterilir ve tutara yazılır (değiştirilebilir). Mikro'da olmayan kişi / kalem
"Mikro'da kayıtlı değil" işaretlenerek serbest yazılır; bunlar hiçbir zaman Mikro'ya yazılmaz.
"Kaydet" yalnız listeye kaydeder. "Öde ve Mikro'ya işle" bugünün tarihiyle Mikro'ya yazar: havale → seçilen bankadan tediye
makbuzu, nakit → seçilen kasadan ödeme fişi, çek → banka hesabından firma çeki (çek çıkış bordrosu). Kredi kartı yalnız
"ödendi" işaretlenir (Mikro'daki firma kredi kartı tanımlarından kart seçilir). Her günün ve haftanın altında toplam ve
havale / nakit / çek / kart dağılımı görünür; gün numarasına ya da hafta kutusuna tıklayarak gün seçilir, üstteki toplamlar
seçili günlere göre değişir (v0.16.20). Ödenen satır ✓ ile görünür, değiştirilemez ve silinemez. Yetki: "Cari ödeme listesi" (Yönetim → kullanıcı yetkileri).

### 2c-14. Yeni raporlar (v0.16.18)

- **Stok ve etiket → Fiyatı değişenler:** tarih aralığında Mikro fiyat değişiklik fişlerine giren ürünler: barkod, ürün, eski ve
  yeni fiyat, değişim %, değişiklik günündeki son alış (KDV dahil) ve kâr oranı (Fiyat değişikliği ekranıyla aynı hesap). Sıralanır, Excel'e aktarılır.
- **Evrak → Hareket görmeyen stoklar:** stoğu olup seçilen aralıkta (bu ay, son 3 / 6 ay, son 1 yıl ya da tarih aralığı) hiç
  satılmayan ürünler, mağaza seçilebilir. Stok değeri = stok × son alış. "Tedarikçi bazında" ile cari cari toplam ve tıklayınca o
  tedarikçinin ürünleri.
- **Raporlar → Cari analiz:** tedarikçi başına dönemde alış, iade, ürünlerinin satışından kalan kâr, firmaya kesilen fiyat farkı
  faturaları (F.FARKI kartları), toplam kazanç ve bugünkü bakiye. Satıra tıklayınca ürün ürün kâr. Tedarikçi: kodu "320." ile
  başlayan cari (appsettings'te CariAnaliz:TedarikciOnEki ile değiştirilebilir).
- **Karlılık analizi:** "Tedarikçi" kırılımı eklendi (tıklayınca o tedarikçinin ürünleri).

Üçü de "Karlılık" yetkisiyle görünür.

### 2c-13. Karlılıkta içine girme ve sıralama (v0.16.17)

Karlılık analizinde tablodaki bir satıra ya da soldaki çubuğa tıklayınca içine girilir: ana grup, reyon, marka → o grubun
ürünleri; mağaza, gün → o mağazanın / günün ana grupları. Üstte seçilenler görünür, "← Tümü" ya da × ile geri çıkılır.
Tablonun sütun başlıklarına tıklayınca sıralanır (tekrar tıklayınca ters).

### 2c-12. Sipariş onayında ürün bilgileri (v0.16.15)

Sipariş onayı ekranında bir talep açılınca her ürünün altında, siparişi veren şube için Mikro'dan canlı olarak: şube stoğu
(ve yoldaki sipariş), önerilen miktar ve son 28 gün satışı, son giriş (tarih, miktar, kimden) ve o günden beri satılan,
son çıkış (satış / sevk), son iade (müşteriden / tedarikçiye) ve diğer şubelerin stoğu görünür. Planlı ve plansız ikisinde de.

### 2c-11. Toptan satış irsaliyesi (v0.16.14, APK 0.13.6)

Terminalde Satış menüsündeki **Toptan satış irsaliyesi** kutusu açıldı. Müşteri seçilir, ürünler okutulur, fiyat KDV dahil
satış fiyatından gelir (değiştirilebilir). Satış faturası gibi **onaysız, doğrudan Mikro'ya** yazılır: depo serisiyle satış
irsaliyesi (evrak tipi 1, çıkış, numara aynı serideki satış irsaliyelerinden devam eder). Faturası Mikro'da merkezde kesilir.
Girmek için kullanıcıda "Satış faturası" yetkisi olmalı.

### 2c-10. Panelden yazdırma (v0.16.12)

Panelin her ekranında sağ altta **🖨 Yazdır** düğmesi var (ya da Ctrl+P). Ekranda açık olan evrak ya da liste, bilgisayarın
kendi yazıcısından A4 olarak basılır: menü, düğmeler, filtreler basılmaz; üstte ekran adı, kullanıcı ve saat yazar.
Geniş tablolar (tedarikçi siparişi gibi) sayfaya sığmazsa yazdırma penceresinde "Yatay" seçin. Mağazanın yazıcısına
göndermek (iade irsaliyesi) ayrıdır: o ekrandaki "Mağaza yazıcısına gönder" düğmesi.

### 2d. Sayım

1. **Sayım başlatma:** Mağaza personeli (yetki: *Sayım yapma*) terminalde menüden **Sayım**'ı açar ya da panelde
   Sayım → "Yeni sayım başlat". Bir depoda aynı anda tek açık sayım olur; birden fazla terminal aynı sayıma okutur.
2. **Okutma:** barkod okutulur → ürün adı görünür → adet girilir → Ekle. Aynı ürün ikinci kez okutulursa adet
   üstüne eklenir (iki rafta duran ürün). Barkod bulunamazsa terminal kırmızı uyarı ve uyarı sesi verir, kabul etmez
   ("yanlış barkod olabilir"). Listede her satır: barkod, toplam adet, ürün adı. Satıra dokunup toplam düzeltilebilir.
3. **Çevrimdışı:** terminal ürün listesini (barkod, ad, birim) cihaza indirir; merkezle bağlantı koparsa barkod
   kontrolü ve okutma aynen devam eder, okutmalar cihazda saklanır. Ekranın üstünde "Çevrimiçi / Çevrimdışı" yazar.
   Bağlantı gelince okutmalar kendiliğinden (20 saniyede bir) ya da "Şimdi gönder" ile merkeze gider. Her okutmanın
   kendi kimliği vardır; bağlantı yarıda koptuğu için tekrar gönderilen okutma **iki kez sayılmaz**. Uygulama
   kapansa, oturum süresi dolsa da okutmalar cihazda kalır; tekrar giriş yapınca gönderilir. Yeni ürün açıldıysa
   "Ürün listesini güncelle" ile liste yenilenir (bağlantı varken listede olmayan barkod merkeze de sorulur).
4. **Bitirme:** bütün okutmalar merkeze gidince "Sayımı bitir, merkeze onaya gönder".
5. **Merkez onayı** (yetki: *Sayım düzeltme ve onay*, mağaza personeline verilemez): panelde Sayım → sayım seçilir.
   Her ürün için okutulan, sayılan, sayım günü sonundaki Mikro stoğu, fark ve fark tutarı (son alış fiyatıyla)
   görünür. Yanlış girilen adet "Sayılan" kutusunda düzeltilir (boş bırakılırsa ürün sayımdan çıkar); düzeltilen
   satırlar renkli görünür, terminalden gelen ilk değer de durur. Eksik ürün barkodla eklenebilir. "Mağazaya geri aç"
   sayımı okutmaya tekrar açar, "İptal et" Mikro'ya hiçbir şey yazmadan kapatır.
6. **Onayla, Mikro'ya işle:** Mikro'da Sayım sonuçları evrakı açılır; stoktan fazla sayılanlar için SYMG serili
   sayım giriş fişi, eksik sayılanlar için SYMC serili sayım çıkış fişi yazılır (Mikro'nun kendi sayım aktarımı
   gibi). Sayılan ürünlerin stoğu sayılan miktara eşitlenir; sayılmayan ürünlere dokunulmaz.

Dikkat: stok, sayım tarihinin **gün sonu** itibarıyla eşitlenir. O günün kasa satışları Mikro'ya aktarılmadan
onaylanırsa fark yanlış çıkar; sayımı kapanıştan sonra ya da açılıştan önce yapıp satışlar Mikro'ya geçtikten sonra
onaylayın. Fiş tutarı son alış fiyatıdır (Mikro giriş fişinde de böyle yapıyor; çıkışta Mikro kendi maliyetini
önerir, bu yalnız maliyet raporunu etkiler, stok miktarını etkilemez). Seriler `Sayim:GirisSerisi` /
`Sayim:CikisSerisi` ayarıyla değiştirilebilir (varsayılan SYMG / SYMC).

**Kontrolsüz ve kontrollü sayım (v0.14, terminal 0.11.0).** Terminalde Sayım kutusu iki seçenek açar:

- **Kontrolsüz sayım:** yukarıdaki akış. Mağaza kendisine söylenen ürünleri sayar, istediği ürünü okutabilir.
- **Kontrollü sayım:** merkez panelde Sayım → **Kontrollü sayım ata** sekmesinde sayıma bir ad verir, ürünleri
  arayıp ekler (ya da Excel'den barkod / stok kodu sütununu yapıştırır), mağazaları işaretler ve "Mağazalara ata"ya
  basar. Her mağaza için ayrı bir sayım açılır. Terminalde Sayım → Kontrollü sayım'da açık atamalar ilerlemesiyle
  görünür. Mağaza **yalnız atanan ürünleri** sayabilir (listede olmayan barkod reddedilir, sunucu da kabul etmez).
  Ekranda "Sayılmayan" ve "Sayılan" sekmeleri vardır; rafta olmayan ürün için **Yok (0)** basılır. Atanan ürünlerin
  hepsine sayı (yoksa 0) girilmeden sayım merkeze gönderilemez, merkez de onaylayamaz; böylece merkeze tam liste
  gelir. Patron onayında Mikro'ya yukarıdaki gibi sayım sonucu ve SYMG / SYMC fişleri yazılır ve **yalnız bu
  ürünlerin** stoğu sayılan miktara eşitlenir (0 girilen ürünün stoğu sıfırlanır). Panelde atama listesinde her
  mağazanın "sayılan / atanan" ilerlemesi ve durumu görünür. Kontrollü sayım bağlantı gerektirir (atanan liste
  merkezdedir); kontrolsüz sayım çevrimdışı da çalışır. Güncellemede `sql/01_butcem_app.sql` yeniden çalıştırılmalı
  (SayimAtamalari ve SayimAtamaUrunleri tabloları ile Sayimlar.AtamaId sütunu eklenir).

### 2e. Etiket tasarımı

Panelde **Etiket tasarımı** (yetki: *Etiket tasarımı*; yönetici her zaman). Etiket değişikliği için program
değişikliği gerekmez:

- Soldan tasarım seçilir. **Raf etiketi** (Orion RAFEAN13DIKEY dizaynı) ve **Manav etiketi** programla gelir;
  değiştirip kaydedilince kayıtlı hali kullanılır, **İlk haline döndür** ile programdaki haline döner.
  **Boş tasarım** ya da **Bunu kopyala** ile yeni tasarım (ör. kampanya, küçük raf, A4 indirim) eklenir.
- Etiket ölçüsü (mm) üstte girilir. **+ Yazı**, **+ Ürün bilgisi** (ürün adı, fiyat, lira / kuruş ayrı, birim,
  fiyat değişim tarihi, eski fiyat, menşei, barkod numarası, stok kodu, reyon, basım tarihi), **+ Barkod**,
  **+ Çizgi**, **+ Çerçeve**, **+ Yerli üretim logosu** ile öğe eklenir.
- Öğeler etiketin üstünde sürüklenir, sağ alt köşeden boyutlandırılır (oklar 0,5 mm, Shift+ok 5 mm taşır;
  Delete siler; Ctrl+Z geri alır). Seçili öğenin yazısı, yazı boyu (mm), yazı tipi, kalınlık, hiza, satır sayısı,
  büyük harf, siyah zemin beyaz yazı ayarları sağda değişir. Bir yazıya sabit metin ve ürün bilgisi birlikte
  yazılabilir: `Menşei: {mensei}` gibi.
- Görüntü yazıcıya gidecek resmin aynısıdır (sunucu çizer). Altındaki kutuya barkod yazılırsa o ürünle gösterilir.
- Yazı kutuya sığmazsa küçülür. İçindeki ürün bilgilerinin hepsi boşsa (menşei girilmemiş, fiyat değişmemiş)
  o öğe hiç basılmaz.
- **Kullanımda** işareti kaldırılan tasarım terminalde ve Etiket ekranında listelenmez. **Sıra** listedeki sırasıdır.
- Kaydedilen tasarım hemen kullanılır; terminal tasarım listesini açılışta ve menüdeki "Yazıcıları yenile" ile alır.

### 2f. Ana sayfa, karlılık ve cari ekstre

- **Günün cirosu** ana sayfadır: üstte ciro (geçen haftanın aynı gününe göre değişimiyle), nakit, kredi kartı ve
  bu ayın brüt kâr oranı; altında son 14 gün / 30 gün / 12 ay ciro grafiği, mağazalar, en çok kâr getiren gruplar
  ve **Bekleyen işler** (onay bekleyen sayım, faturalanmamış alış irsaliyesi, 7 gün içinde vadesi gelen çek /
  senet, bugün fiyatı değişen ürün). Bekleyen işlerde kişi yalnız yetkisi olan ekranların maddelerini görür;
  satıra tıklayınca ilgili ekran açılır. Bugüne bakılırken sayfa 5 dakikada bir kendiliğinden yenilenir.
- **Karlılık analizi** (yetki: *Karlılık analizi*): Mikro'da maliyetlendirme çalıştırılmadığı için maliyet, ürünün
  satıldığı gün geçerli son alış fiyatıdır (iskontolu, KDV hariç). Alış kaydı olmayan ürünler ve alışı koli / kasa
  ile girilmiş (alış fiyatı satışın 3 katından fazla ya da %5'inden az) ürünler kâra katılmaz; ekrandaki
  **ürünleri göster** listesinden kontrol edilir. Mağaza personeli yalnız kendi deposunu görür.
- **Cari ekstre**: satıra tıklayınca evrakın içeriği açılır (faturada ürün satırları ve toplamlar, çek / senet
  evrakında belgeler, aynı evrakın diğer satırları).

## 3. Mağaza bilgisayarı: yazdırma programı

Her mağazada bir kez yapılır.

1. Yazıcıların Windows sürücüleri kurulu ve deneme sayfası basıyor olmalı (Xprinter XP-470B, Argox OS-214 plus,
   Epson L3250, Brother). Etiket yazıcılarında sürücüdeki kâğıt ölçüsünü etiket ölçüsüne ayarlayın.
2. Panelde **Yönetim → Mağaza bilgisayarları**: bilgisayara bir ad verin (ör. `SOLAK-KASA1`), mağazayı seçin,
   **Ekle**. Ekranda çıkan **anahtarı kopyalayın**, bir daha gösterilmez.
3. `ButcemYazdirma` klasörünü bilgisayara kopyalayın, örneğin `C:\Butcem\Yazdirma`. `appsettings.json` içinde:
   - `Sunucu`: `http://SUNUCU-IP:5080`
   - `Ad`: 2. adımda verdiğiniz ad (birebir aynı)
   - `Anahtar`: kopyaladığınız anahtar
4. Komut isteminde `C:\Butcem\Yazdirma\ButcemYazdirma.exe yazicilar` çalıştırın: bilgisayardaki yazıcı adlarını
   listeler.
5. Panelde **Yönetim → Yazıcılar**: bilgisayarı seçin, görünen bir ad yazın (ör. "Raf yazıcısı"), 4. adımdaki
   Windows yazıcı adını **birebir** yapıştırın, modeli seçin:
   - Xprinter XP-470B → **TSPL**
   - Argox OS-214 plus → **EPL**
   - Epson / Brother → **A4** (etiketler A4 sayfaya 2 x 7 dizilir)
6. Hizmet olarak kurun (yönetici komut isteminde):

   ```
   sc create ButcemYazdirma binPath= "C:\Butcem\Yazdirma\ButcemYazdirma.exe" start= auto
   sc start ButcemYazdirma
   ```

   Panelde **Yönetim → Mağaza bilgisayarları** listesinde "Son görülme" birkaç saniye içinde dolmalıdır.
   A4 yazıcı hizmet olarak basmazsa (bazı sürücüler hizmetten basmayı sevmez), hizmeti silip
   (`sc delete ButcemYazdirma`) programı Görev Zamanlayıcı ile "kullanıcı oturum açtığında" başlatın.
7. Panelde **Etiket** sayfasından bir ürün okutup basın. İş "Basıldı" olmalı; hata varsa sebebi yazar.

Etiketler yazıcıya resim olarak gönderilir; bu yüzden Türkçe karakterler ve ₺ işareti yazıcı fontundan bağımsız
olarak doğru çıkar.

## 4. El terminali (iData T1 Pro)

1. `ButcemTerminal.apk` dosyasını terminale kopyalayın (USB ya da paylaşım), açın. "Bilinmeyen kaynaklardan
   yüklemeye izin ver" sorulursa izin verin.
2. İlk açılışta **⚙ Ayarlar**'a girilir: **sunucu adresi** (`http://SUNUCU-IP:5080`), kullanıcı adı, şifre ve
   isteğe bağlı **ayarlar şifresi** (rakam; verilirse Ayarlar her açılışta bunu sorar, personel bilgileri
   değiştiremez). **Bağlantıyı dene** ile kontrol edip **Kaydet** deyin. Bundan sonra personel yalnız **Giriş**'e
   basar. Her terminal için panelden **Mağaza personeli** tipinde ayrı kullanıcı açın; kullanıcı mağazasına bağlıdır.
3. Okuyucu ayarı (iData **ScanWedge / Tarayıcı Ayarları**), ikisinden biri:
   - **Çıkış modu: Yayın (Broadcast)**, eylem `android.intent.action.SCANRESULT`, ek alan `value`
     (iData'nın varsayılanı), ya da
   - **Klavye (Keyboard) modu** ve "sonuna Enter ekle" açık.
4. Ana menü kutulardan oluşur (0.6.0): **Alış**, **Satış**, **Depolar arası sevk**, **Fiyat sorgu**, **Etiket**,
   **Sayım**, **Bekleyen işlemler** (sayı rozetiyle), **Gönder** ve **Ayarlar**. Kullanıcının yetkisi olmayan kutu
   görünmez (Alış: *Alış faturası*, Satış: *Satış faturası*, Etiket: *Etiket basma*, Sevk: *Depolar arası sevk*,
   Sayım: *Sayım yapma*). **Gönder**, cihazda bekleyen işlemleri hemen merkeze yollar.
   - **Alış** içinde: *Alış faturası*, *Toptan alış irsaliyesi*, *Bekleyen irsaliye → fatura*.
   - **Satış** içinde: *Satış faturası*; *Toptan satış irsaliyesi* Mikro'daki örnek evrakla doğrulanınca açılacak.
   - **Siparişler** içinde (0.7.0; yetki *Sipariş talebi*): *Planlı sipariş*, *Plansız sipariş*, *Verilen siparişler*.
     Sipariş patron onayından sonra Mikro'ya aktarılır (yükseltme notlarındaki v0.10 paragrafı).
   - Evrak ekranı: üstte cari (dokunup ünvanla aranır), depo (mağaza kullanıcısında kendi deposu) ve fatura /
     irsaliye no; altta okutulan ürünler (kod, ad, birim, miktar, fiyat). Her okutma 1 ekler; satıra dokunarak
     miktar ve fiyat değişir, satır silinir. Alışta fiyat son alış fiyatıdır (KDV hariç), satışta satış listesi
     fiyatıdır (KDV dahil). Bağlantı yoksa evrak cihazda bekler, gelince Mikro'ya **bir kez** yazılır
     (cari seçimi için bağlantı gerekir).
   - **Miktar penceresi** (0.8.1): sevk, alış / satış faturası, irsaliye ve siparişte ürün okutulunca miktar sorulur
     (varsayılan 1, yazıp Enter). Pencere açıkken sıradaki ürün okutulursa önceki yazılan miktarla eklenir.
     Fiyat sorguda pencere yoktur; sayımda adet alanı zaten vardır.
   - Yeni evrak türü eklemek için `AltMenuActivity.java` içindeki listeye bir satır eklemek yeterlidir.
   - **Fiyat sorgu:** barkod okutulur → ürün adı, satış fiyatı, fiyat değişim tarihi, mağazaların stokları.
   - **Etiket:** **Listeye ekle** (ya da **Adet…**) ile etiket listesi oluşur; tasarım ve mağaza yazıcısı seçilip
     **Bas** denir. Sağ üst menüde **Bugün fiyatı değişenleri ekle** vardır.
5. Sevk: **Depolar arası sevk** kutusu, çıkış deposu terminalin mağazasıdır. Gidecek depo seçilir,
   ürünler okutulur (her okutma 1 ekler, dokunarak miktar değişir), **Sevki kaydet** denir.
6. Sayım: menüden **Sayım** (yetki: *Sayım yapma*). İlk açılışta ürün listesi cihaza iner (bağlantı gerekir).
   Ayrıntı: bölüm 2d.
7. **Bağlantı yokken (çevrimdışı) çalışma** (0.5.0): terminal ürün listesini satış fiyatı, fiyat değişim tarihi ve
   kendi deposunun stoğuyla cihaza indirir (açılışta liste 6 saatten eskiyse kendiliğinden, menüden **Ürün listesini
   güncelle** ile elle). Ekranın üstündeki satır bağlantıyı, bekleyen işlem sayısını ve listenin saatini gösterir;
   dokununca **Bekleyen işlemler** açılır.
   - **Fiyat sorgu:** okutulan ürün önce cihazdaki listeden hemen gösterilir, bağlantı varsa merkezden güncel fiyat
     ve tüm depoların stoğu gelir. Bağlantı yoksa "Çevrimdışı: cihazdaki listeden (saat)" yazar.
   - **Etiket:** liste çevrimdışı hazırlanır; **Bas** denince istek cihaza yazılır, bağlantı gelince yazıcı
     kuyruğuna gider. Yazıcı ve tasarım listeleri son alınan haliyle seçilebilir. "Bugün fiyatı değişenleri ekle"
     çevrimdışıyken cihazdaki listeye göre çalışır.
   - **Sevk:** ürünler cihazdaki listeden bulunur; **Sevki kaydet** denince fiş cihaza yazılır, bağlantı gelince
     Mikro'ya kaydedilir (fiş tarihi kaydedildiği gündür). Maliyet bilinmiyorsa kayıtta merkez hesaplar.
   - **Sayım:** bölüm 2d; aynı ürün listesini kullanır.
   - Bekleyen işlemler uygulama açıkken 20 saniyede bir gönderilir. Her işlemin kimliği vardır; cevap yolda
     kaybolup tekrar gönderilse de merkezde **bir kez** yapılır (aynı sevk iki kez yazılmaz, etiket iki kez basılmaz).
   - Merkez kabul etmezse (ör. depo kilitli) işlem "Kabul edilmedi" sebebiyle listede kalır; kaydı panelden
     ya da terminalden yeniden girin. Oturum süresi dolarsa işlemler cihazda kalır, tekrar giriş yapınca gider.
   - 0.5.0 eski APK'nın üzerine kurulur; ayarlar ve gönderilmemiş sayım okutmaları silinmez.
   - 0.6.0 da eskisinin üzerine kurulur. Açık oturum varsa doğrudan menü gelir; çıkış yapılınca giriş bilgilerini
     bir kez Ayarlar'a kaydedin. Terminal evrakları için API'nin de v0.9.1 olması gerekir.

APK'yı güncellemek için aynı imza anahtarı (`butcem.keystore`, şifresi `butcem123`) gerekir; bu dosyayı saklayın.
Kaybolursa yeni sürüm kurmadan önce eskisini kaldırmak gerekir.

## 5. Güvenlik

- API'yi internete doğrudan açmayın; mağazalar ve terminaller VPN üzerinden bağlansın. Dış ağa açmak gerekirse
  önüne HTTPS sağlayan bir ters vekil (IIS / Caddy / nginx) ve güvenlik duvarında IP kısıtı koyun.
- Orion'un `TBL_SUBE_MAIN` tablosunda `sa` şifresi düz metin duruyor. `sa` şifresini değiştirip Orion'a ayrı,
  yetkisi kısıtlı bir giriş tanımlamanızı öneririm.
- Her giriş ve etiket baskısı `ButcemApp.dbo.IslemLog` tablosuna yazılır.

## 6. Bilinen eksikler ve sıradaki işler

- **Manav etiketi** ve **A4** için programla gelen tasarım yer tutucudur; panelin Etiket tasarımı ekranından
  istediğiniz gibi değiştirilebilir (bölüm 2e). A4 yazıcıda etiketler seçilen tasarımın ölçüsünde sayfaya dizilir.
- Merkez Orion'da şube Z raporları gecikmeli, Aktaş kasaları (11, 12) çoğunlukla eksik. Günün cirosu ekranı bu
  yüzden mağaza bazında "son güncelleme" saatini gösterir. Şube Orion veritabanlarına VPN'den erişilebiliyorsa
  kaynak olarak eklenmesi bunu çözer.
- APK gerçek iData cihazında henüz denenmedi; ilk kurulumda okuyucu modunu kontrol edin. Fiyat sorgu, etiket,
  sevk ve sayımın çevrimdışı çalışması cihazda (Wi-Fi kapatılarak) denenmeli.
- Bekleyen işlemler terminal uygulaması açıkken gönderilir; uygulama kapalıyken arka planda gönderim yoktur.
- Yazma özellikleri kopya veritabanında denendi; canlıda `Yazma:Acik` sizin onayınızla açılacak.
- Satış irsaliyesi, iade faturaları, çeki bankaya tahsile verme ve senetler henüz yok.
- Kopyadaki portföyde 2021-2024 vadeli, hâlâ ÇEK KASASI'nda görünen müşteri çekleri var; Mikro'da
  kapatılmamış olabilirler.

## 7. Geliştirici notları

```
# API (Linux/Windows):  dotnet build ; dotnet run --project src/Butcem.Api
# Windows paketi:       dotnet publish src/Butcem.Api -c Release -r win-x64 --self-contained -o yayin/ButcemApi
#                       dotnet publish src/Butcem.Yazdirma -c Release -o yayin/ButcemYazdirma
# Panel:                cd web && npm install && npm run build      (çıktı src/Butcem.Api/wwwroot)
# APK:                  android/derle.sh   (javac + dx + aapt + apksigner; Gradle gerekmez)
```

**Her değişiklikten önce ve sonra:** `dotnet test` (tests/Butcem.Tests). Testler kopya veritabanına bağlanır
(`appsettings.Local.json`) ve Mikro'ya yazmaz: her ekranın okuma uçlarının cevap verdiğini, yetkilerin (giriş yok
→ 401, yetki yok → 403, mağaza başka depo → red) ve kayıt doğrulamalarının eskisi gibi çalıştığını, sipariş
hesabını ve eski yetki varsayılanlarını kontrol eder. Canlı veritabanını gösteren ayarla çalıştırmayın
(`test_magaza` kullanıcısı ekler). Yeni ekran eklenince okuma ucu `EkranlarTesti` listesine eklenir.

Kod düzeni: `src/Butcem.Api/Features` her ekranın uç noktaları, `Infrastructure` bağlantı / yetki / Mikro kodları,
`Etiket` etiket çizimi ve yazıcı komutları (TSPL, EPL, A4), `sql` kurulum betikleri.

### 2c-16. Tekrarlanan ödemeler (v0.16.22)

Cari ödeme listesinde yeni ödeme eklerken "Tekrar" seçilebilir: tek sefer, her hafta (aynı gün), iki haftada bir ya da her ayın aynı günü (o gün olmayan aylarda ayın son günü), seçilen son ödeme tarihine kadar (en fazla 2 yıl). Her tarih takvimde ayrı, "↻" işaretli ödeme olarak görünür; tek tek değiştirilip ödenir. "Bu ve sonrakileri sil" tekrarın o günden sonraki ödenmemiş ödemelerini topluca siler.
**Kurulumda `sql/01_butcem_app.sql` bir kez daha çalıştırılmalı** (CariOdemeleri tablosuna SeriId ve Tekrar sütunları eklenir; mevcut kayıtlar etkilenmez).

### 2c-17. Terminal evrak ekranı (terminal 0.13.7)

- Evrak dibinde çerçeveli toplam kutusu: toplam satır, ürün sayısı, birim birim toplam girilen miktar ve tutar (satış faturası / irsaliyesi, plansız alış, iade; planlı mal kabulde satır sayısı, girilen ve sipariş miktarı).
- Okutulan her satır ayrı çerçeveli kart olarak görünür.
- "Aynı ürünü tek satırda birleştir" kutusu (cihazda hatırlanır). Kapalıyken her okutma ayrı satır olur. Satıra dokununca "Satırı ayır" (bir miktarı yeni satıra alır) ve aynı ürünün birden fazla satırı varsa "Birleştir". Alış irsaliyesi taleplerinde merkez aynı ürünü yine tek satırda toplar; satışta satırlar ayrı yazılır.
- "📷 Fotoğraf ekle" planlı ve plansız mal kabulde ekranın üstüne alındı. Fotoğraflar evrakla merkeze gider: Alış irsaliyesi onayı › talep › "📷 Fotoğraf" ve Evrak fotoğrafları sayfası.
