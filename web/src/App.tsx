import { useEffect, useState } from "react";
import { api, Oturum, oturumDustugunde, oturumOku, oturumYaz, yetkili } from "./api";
import { Ikon, IkonAdi } from "./ikonlar";
import Cari from "./sayfalar/Cari";
import Cek from "./sayfalar/Cek";
import CekIslem from "./sayfalar/CekIslem";
import Ciro from "./sayfalar/Ciro";
import Etiket from "./sayfalar/Etiket";
import EvrakFoto from "./sayfalar/EvrakFoto";
import EtiketTasarim from "./sayfalar/EtiketTasarim";
import Fatura from "./sayfalar/Fatura";
import Fiyat from "./sayfalar/Fiyat";
import CariOdeme from "./sayfalar/CariOdeme";
import CariAnaliz from "./sayfalar/CariAnaliz";
import HareketsizStok from "./sayfalar/HareketsizStok";
import FiyatDegisenler from "./sayfalar/FiyatDegisenler";
import Karlilik from "./sayfalar/Karlilik";
import PersonelFoy from "./sayfalar/PersonelFoy";
import Kasa from "./sayfalar/Kasa";
import Giris from "./sayfalar/Giris";
import HizliErisim from "./sayfalar/HizliErisim";
import Satis from "./sayfalar/Satis";
import Sayim from "./sayfalar/Sayim";
import Sevk from "./sayfalar/Sevk";
import Siparis from "./sayfalar/Siparis";
import SiparisOnay from "./sayfalar/SiparisOnay";
import OdemeOnay from "./sayfalar/OdemeOnay";
import AlisIrsaliyeOnay from "./sayfalar/AlisIrsaliyeOnay";
import Yonetim from "./sayfalar/Yonetim";

type Sayfa = "hizli" | "ciro" | "satis" | "karlilik" | "carianaliz" | "cari" | "personel" | "cek" | "cekislem" | "fatura" | "kasa" | "sevk" | "foto" | "siparis" | "siparisonay" | "odemeonay" | "cariodeme" | "alisirsonay" | "sayim" | "fiyat" | "hareketsiz" | "fiyatdegisen" | "etiket" | "etikettasarim" | "yonetim";
// Her sayfa, listelenen yetkilerden birine sahip kullanıcıya görünür (admin hepsini görür). Menüde gruba göre sıralanır.
const SAYFALAR: { id: Sayfa; ad: string; yetki: string[]; grup: string; ikon: IkonAdi }[] = [
  { id: "ciro", ad: "Günün cirosu", yetki: ["ciro"], grup: "Raporlar", ikon: "ciro" },
  { id: "satis", ad: "Satış raporu", yetki: ["satis_raporu"], grup: "Raporlar", ikon: "rapor" },
  { id: "karlilik", ad: "Karlılık analizi", yetki: ["karlilik"], grup: "Raporlar", ikon: "kar" },
  { id: "carianaliz", ad: "Cari analiz", yetki: ["karlilik"], grup: "Raporlar", ikon: "cari" },
  { id: "cari", ad: "Cari ekstre", yetki: ["cari_ekstre"], grup: "Raporlar", ikon: "cari" },
  { id: "personel", ad: "Personel föyü", yetki: ["cari_ekstre"], grup: "Raporlar", ikon: "cari" },
  { id: "cek", ad: "Çek raporu", yetki: ["cek_raporu"], grup: "Raporlar", ikon: "cek" },
  { id: "hizli", ad: "Mikro hızlı erişim", yetki: ["alis_fatura", "cari_ekstre", "cek_cikis", "fiyat_degisikligi", "kasa", "tediye"], grup: "Evrak", ikon: "fatura" },
  { id: "cekislem", ad: "Çek giriş / çıkış", yetki: ["cek_giris", "cek_cikis"], grup: "Evrak", ikon: "cek" },
  { id: "fatura", ad: "Fatura ve irsaliye", yetki: ["alis_fatura", "satis_fatura"], grup: "Evrak", ikon: "fatura" },
  { id: "kasa", ad: "Kasa ve ödemeler", yetki: ["kasa", "tediye"], grup: "Evrak", ikon: "nakit" },
  { id: "sevk", ad: "Depolar arası sevk", yetki: ["sevk", "sevk_onay"], grup: "Evrak", ikon: "sevk" },
  { id: "foto", ad: "Evrak fotoğrafları", yetki: ["alis_fatura", "alis_irsaliye", "satis_fatura", "sevk"], grup: "Evrak", ikon: "fatura" },
  { id: "siparis", ad: "Sipariş", yetki: ["siparis"], grup: "Evrak", ikon: "siparis" },
  { id: "siparisonay", ad: "Sipariş onayı", yetki: ["siparis_onay", "siparis_talep"], grup: "Evrak", ikon: "siparis" },
  { id: "alisirsonay", ad: "Alış irsaliyesi onayı", yetki: ["alis_irsaliye_onay", "alis_irsaliye"], grup: "Evrak", ikon: "fatura" },
  { id: "odemeonay", ad: "Ödeme onayı", yetki: ["odeme_onay", "odeme_talep"], grup: "Evrak", ikon: "nakit" },
  { id: "cariodeme", ad: "Cari ödeme listesi", yetki: ["cari_odeme"], grup: "Evrak", ikon: "nakit" },
  { id: "sayim", ad: "Sayım", yetki: ["sayim", "sayim_onay"], grup: "Evrak", ikon: "sayim" },
  { id: "hareketsiz", ad: "Hareket görmeyen stoklar", yetki: ["karlilik"], grup: "Evrak", ikon: "sayim" },
  { id: "fiyat", ad: "Fiyat değişikliği", yetki: ["fiyat_degisikligi"], grup: "Stok ve etiket", ikon: "fiyat" },
  { id: "fiyatdegisen", ad: "Fiyatı değişenler", yetki: ["fiyat_degisikligi"], grup: "Stok ve etiket", ikon: "fiyat" },
  { id: "etiket", ad: "Etiket bas", yetki: ["etiket"], grup: "Stok ve etiket", ikon: "etiket" },
  { id: "etikettasarim", ad: "Etiket tasarımı", yetki: ["etiket_tasarim"], grup: "Stok ve etiket", ikon: "tasarim" },
  { id: "yonetim", ad: "Yönetim", yetki: [], grup: "", ikon: "yonetim" },
];

const ROL_ADI: Record<Oturum["rol"], string> = { admin: "Yönetici", merkez: "Merkez", magaza: "Mağaza" };
const basHarfler = (ad: string) => ad.split(/\s+/).filter(Boolean).slice(0, 2).map((p) => p[0]).join("").toLocaleUpperCase("tr-TR");

export default function App() {
  const [oturum, setOturum] = useState<Oturum | null>(oturumOku());
  const izinli = SAYFALAR.filter((s) => yetkili(oturum, ...s.yetki));
  // Adres: #sayfa ya da #sayfa/sekme (ör. #fatura/alis). Sekme, sayfanın ilk açılacak sekmesidir.
  const adresOku = () => location.hash.slice(1).split("/") as [Sayfa, string?];
  const [sayfa, setSayfa] = useState<Sayfa>(() => adresOku()[0] || "ciro");
  const [sekme, setSekme] = useState<string | undefined>(() => adresOku()[1]);

  useEffect(() => { oturumDustugunde(() => { oturumYaz(null); setOturum(null); }); }, []);
  // Yönetici yetkileri değiştirdiyse menü yeniden giriş gerekmeden güncellensin.
  useEffect(() => {
    if (!oturum) return;
    api.get<Omit<Oturum, "token">>("/api/ben").then((b) => {
      const o = { ...oturum, ...b };
      oturumYaz(o);
      setOturum(o);
    }).catch(() => {});
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [oturum?.token]);
  const [menuAcik, setMenuAcik] = useState(false);
  useEffect(() => { if (adresOku()[0] !== sayfa) location.hash = sayfa; setMenuAcik(false); }, [sayfa]); // eslint-disable-line react-hooks/exhaustive-deps
  // Ana sayfadaki kısayollar (ör. "Karlılık analizi →") başka sayfaya geçmek için adresi değiştirir.
  useEffect(() => {
    const f = () => { const [s, t] = adresOku(); setSayfa(s || "ciro"); setSekme(t); };
    window.addEventListener("hashchange", f);
    return () => window.removeEventListener("hashchange", f);
  }, []);

  if (!oturum) return <Giris girdi={(o) => { oturumYaz(o); setOturum(o); }} />;
  const aktif = izinli.find((s) => s.id === sayfa) ?? izinli[0];
  const depoKilidi = oturum.rol === "magaza" ? oturum.depoNo : null;

  return (
    <div className="kabuk">
      <nav className={menuAcik ? "acik" : ""}>
        <div className="marka">
          <span className="logo">B</span>Bütçem
          <button className="menu-dugme" aria-label="Menü" onClick={() => setMenuAcik(!menuAcik)}><Ikon ad="menu" /></button>
        </div>
        <div className="menu">
          {izinli.map((s, i) => [
            s.grup !== izinli[i - 1]?.grup && <div key={"g" + s.grup} className={"grup" + (s.grup ? "" : " bos")}>{s.grup}</div>,
            <button key={s.id} className={s.id === aktif?.id ? "aktif" : ""} onClick={() => { setSayfa(s.id); setSekme(undefined); }}>
              <Ikon ad={s.ikon} />{s.ad}
            </button>,
          ])}
        </div>
        <div className="kullanici">
          <span className="avatar">{basHarfler(oturum.adSoyad)}</span>
          <span className="kim"><b>{oturum.adSoyad}</b><small>{ROL_ADI[oturum.rol] ?? oturum.rol}</small></span>
          <button className="cikis" title="Çıkış" aria-label="Çıkış" onClick={() => { oturumYaz(null); setOturum(null); }}><Ikon ad="cikis" /></button>
        </div>
      </nav>
      <main style={{ ["--grup" as string]: aktif?.grup ? `"${aktif.grup}"` : `""` }}>
        {aktif && <button className="yazdir-dugme ikincil" title="Ekrandaki evrakı / listeyi yazdır (Ctrl+P)" onClick={() => window.print()}>🖨 Yazdır</button>}
        <div className="baski-bilgi">Bütçem · {aktif?.ad} · {oturum.adSoyad} · {new Date().toLocaleString("tr-TR")}</div>
        {!aktif && <p className="not">Size henüz bir ekran yetkisi verilmemiş. Yöneticinize başvurun.</p>}
        {aktif?.id === "hizli" && <HizliErisim oturum={oturum} />}
        {aktif?.id === "ciro" && <Ciro oturum={oturum} />}
        {aktif?.id === "satis" && <Satis depoKilitli={depoKilidi != null} />}
        {aktif?.id === "karlilik" && <Karlilik depoKilitli={depoKilidi != null} />}
        {aktif?.id === "carianaliz" && <CariAnaliz depoKilitli={depoKilidi != null} />}
        {aktif?.id === "cari" && <Cari />}
        {aktif?.id === "personel" && <PersonelFoy />}
        {aktif?.id === "cek" && <Cek />}
        {aktif?.id === "cekislem" && <CekIslem oturum={oturum} />}
        {aktif?.id === "fatura" && <Fatura depoNo={depoKilidi} oturum={oturum} ilkSekme={sekme} />}
        {aktif?.id === "kasa" && <Kasa oturum={oturum} ilkSekme={sekme} />}
        {aktif?.id === "sevk" && <Sevk depoNo={depoKilidi} gonderYetkisi={yetkili(oturum, "sevk")} onayYetkisi={yetkili(oturum, "sevk_onay")} />}
        {aktif?.id === "foto" && <EvrakFoto />}
        {aktif?.id === "siparis" && <Siparis depoNo={depoKilidi} />}
        {aktif?.id === "siparisonay" && <SiparisOnay onayYetkisi={yetkili(oturum, "siparis_onay")} />}
        {aktif?.id === "alisirsonay" && <AlisIrsaliyeOnay onayYetkisi={yetkili(oturum, "alis_irsaliye_onay")} />}
        {aktif?.id === "cariodeme" && <CariOdeme />}
        {aktif?.id === "odemeonay" && <OdemeOnay onayYetkisi={yetkili(oturum, "odeme_onay")} />}
        {aktif?.id === "sayim" && <Sayim oturum={oturum} depoNo={depoKilidi} />}
        {aktif?.id === "fiyat" && <Fiyat />}
        {aktif?.id === "hareketsiz" && <HareketsizStok depoKilitli={depoKilidi != null} />}
        {aktif?.id === "fiyatdegisen" && <FiyatDegisenler />}
        {aktif?.id === "etiket" && <Etiket />}
        {aktif?.id === "etikettasarim" && <EtiketTasarim />}
        {aktif?.id === "yonetim" && <Yonetim />}
      </main>
    </div>
  );
}
