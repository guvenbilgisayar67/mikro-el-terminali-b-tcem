import { useState } from "react";
import { ayBasi, bugun, csvIndir, isoGun, miktar, para, paraTam, qs, tarih } from "../api";
import { Cipler, Durum, Kart, useVeri } from "../ortak";

type Satir = {
  kod: string; barkod: string; ad: string; birim: string; anagrup: string; stok: number; sonAlis: number | null; deger: number | null;
  sonSatis: string | null; sonGiris: string | null; cariKod: string; cariAd: string; gun: number | null;
};
type Cari = { cariKod: string; cariAd: string; urun: number; deger: number; enEskiSatis: string | null };
type Sonuc = { bas: string; bit: string; urun: number; deger: number; satirlar: Satir[]; cariler: Cari[] };
type Depo = { no: number; ad: string };
type Donem = "ay" | "3" | "6" | "12";
type SiraAlan = "ad" | "barkod" | "anagrup" | "stok" | "deger" | "sonSatis" | "sonGiris" | "cariAd";

const ayOnce = (n: number) => { const d = new Date(); d.setMonth(d.getMonth() - n); return isoGun(d); };
const DONEMLER: [Donem, string][] = [["ay", "Bu ay"], ["3", "Son 3 ay"], ["6", "Son 6 ay"], ["12", "Son 1 yıl"]];

/** Stoğu olup seçilen aralıkta hiç satılmayan ürünler; tedarikçi (cari) bazında da. */
export default function HareketsizStok({ depoKilitli }: { depoKilitli: boolean }) {
  const [f, setF] = useState({ bas: ayOnce(3), bit: bugun(), depo: "" });
  const [donem, setDonem] = useState<Donem | null>("3");
  const [gorunum, setGorunum] = useState<"urun" | "cari">("urun");
  const [cari, setCari] = useState<Cari | null>(null);
  const [ara, setAra] = useState("");
  const [sira, setSira] = useState<{ alan: SiraAlan; azalan: boolean }>({ alan: "deger", azalan: true });
  const depolar = useVeri<Depo[]>("/api/depolar");
  const { veri, hata, yukleniyor } = useVeri<Sonuc>(`/api/hareketsiz-stok?${qs(f)}`);

  const donemSec = (d: Donem) => { setDonem(d); setF({ ...f, bas: d === "ay" ? ayBasi() : ayOnce(+d), bit: bugun() }); };
  const a = ara.trim().toLocaleLowerCase("tr-TR");
  const satirlar = (veri?.satirlar ?? [])
    .filter((s) => (!cari || s.cariKod === cari.cariKod) && (!a || s.ad.toLocaleLowerCase("tr-TR").includes(a) || s.barkod.includes(a)))
    .sort((x, y) => {
      const p = x[sira.alan], q = y[sira.alan];
      if (p == null || q == null) return p == null && q == null ? 0 : p == null ? 1 : -1;
      const k = typeof p === "string" ? p.localeCompare(String(q), "tr") : (p as number) - (q as number);
      return sira.azalan ? -k : k;
    });
  const toplamDeger = satirlar.reduce((t, s) => t + (s.deger ?? 0), 0);
  const Baslik = ({ alan, ad, sag = false }: { alan: SiraAlan; ad: string; sag?: boolean }) => (
    <th className={(sag ? "s " : "") + "siralanir"} title="Sıralamak için tıklayın"
      onClick={() => setSira((s) => (s.alan === alan ? { alan, azalan: !s.azalan } : { alan, azalan: alan === "stok" || alan === "deger" }))}>
      {ad}{sira.alan === alan ? (sira.azalan ? " ▼" : " ▲") : ""}
    </th>
  );

  return (
    <section>
      <header className="sayfa-baslik">
        <h1>Hareket görmeyen stoklar</h1>
        <div className="filtre">
          <Cipler<Donem> secenekler={DONEMLER} deger={donem} degisti={donemSec} />
          <input type="date" aria-label="Başlangıç" value={f.bas} max={f.bit} onChange={(e) => { setDonem(null); setF({ ...f, bas: e.target.value }); }} />
          <input type="date" aria-label="Bitiş" value={f.bit} max={bugun()} onChange={(e) => { setDonem(null); setF({ ...f, bit: e.target.value }); }} />
          {!depoKilitli && (
            <select aria-label="Mağaza" value={f.depo} onChange={(e) => setF({ ...f, depo: e.target.value })}>
              <option value="">Mağaza: Tümü</option>
              {depolar.veri?.map((d) => <option key={d.no} value={d.no}>{d.ad}</option>)}
            </select>
          )}
          {veri && (
            <button className="ikincil" onClick={() => csvIndir(`hareketsiz_stok_${f.bas}_${f.bit}.csv`,
              ["Barkod", "Ürün", "Ana grup", "Stok", "Birim", "Son alış", "Stok değeri", "Son satış", "Son giriş", "Tedarikçi kodu", "Tedarikçi"],
              satirlar.map((s) => [s.barkod, s.ad, s.anagrup, s.stok, s.birim, s.sonAlis, s.deger, tarih(s.sonSatis), tarih(s.sonGiris), s.cariKod, s.cariAd]))}>
              Excel'e aktar
            </button>
          )}
        </div>
      </header>
      <p className="not">Stoğu olup {tarih(f.bas)} – {tarih(f.bit)} arasında hiç satılmayan ürünler. Tedarikçi: ürünün son alışının carisi.
        Stok değeri: stok × son alış fiyatı (KDV hariç).</p>
      <Durum hata={hata} yukleniyor={yukleniyor} />
      {veri && (
        <>
          <div className="kartlar">
            <Kart baslik="Hareketsiz ürün" deger={miktar(veri.urun)} />
            <Kart baslik="Bağlı stok değeri" deger={`${paraTam(veri.deger)} ₺`} alt="son alış fiyatıyla" />
            <Kart baslik="Tedarikçi" deger={miktar(veri.cariler.length)} />
          </div>
          <div className="filtre">
            <Cipler<"urun" | "cari"> secenekler={[["urun", "Ürünler"], ["cari", "Tedarikçi bazında"]]} deger={gorunum} degisti={(g) => { setGorunum(g); if (g === "cari") setCari(null); }} />
            {gorunum === "urun" && <input placeholder="Ürün adı ya da barkod" value={ara} onChange={(e) => setAra(e.target.value)} />}
            {cari && gorunum === "urun" && (
              <span className="pill mavi">Tedarikçi: <b>{cari.cariAd}</b> <button className="sil" title="Kaldır" onClick={() => setCari(null)}>×</button></span>
            )}
          </div>
          {gorunum === "cari" ? (
            <table>
              <thead><tr><th>Tedarikçi</th><th className="s">Hareketsiz ürün</th><th className="s">Stok değeri</th><th className="s">Pay</th></tr></thead>
              <tbody>
                {veri.cariler.map((c) => (
                  <tr key={c.cariKod} className="tiklanir" title="Ürünlerini görmek için tıklayın" onClick={() => { setCari(c); setGorunum("urun"); }}>
                    <td className="b">{c.cariAd} <span className="soluk">›</span><br /><small className="not">{c.cariKod}</small></td>
                    <td className="s">{c.urun}</td>
                    <td className="s b">{paraTam(c.deger)}</td>
                    <td className="s">{veri.deger ? `%${((c.deger / veri.deger) * 100).toLocaleString("tr-TR", { maximumFractionDigits: 1 })}` : ""}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          ) : (
            <>
              <p className="not">{satirlar.length} ürün · {paraTam(toplamDeger)} ₺</p>
              <table>
                <thead>
                  <tr>
                    <Baslik alan="barkod" ad="Barkod" /><Baslik alan="ad" ad="Ürün" /><Baslik alan="anagrup" ad="Ana grup" />
                    <Baslik alan="stok" ad="Stok" sag /><Baslik alan="deger" ad="Stok değeri" sag />
                    <Baslik alan="sonSatis" ad="Son satış" /><Baslik alan="sonGiris" ad="Son giriş" /><Baslik alan="cariAd" ad="Tedarikçi" />
                  </tr>
                </thead>
                <tbody>
                  {satirlar.slice(0, 3000).map((s) => (
                    <tr key={s.kod}>
                      <td>{s.barkod}</td>
                      <td className="b">{s.ad}</td>
                      <td>{s.anagrup}</td>
                      <td className="s">{miktar(s.stok)} {s.birim}</td>
                      <td className="s b">{s.deger == null ? <span className="soluk">alış yok</span> : para(s.deger)}</td>
                      <td>{s.sonSatis ? tarih(s.sonSatis) : <span className="soluk">hiç satılmamış</span>}</td>
                      <td>{tarih(s.sonGiris)}</td>
                      <td className="kisalt" title={s.cariAd}>{s.cariAd}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
              {satirlar.length > 3000 && <p className="not">İlk 3000 ürün gösteriliyor; tümü Excel'e aktarılır.</p>}
            </>
          )}
        </>
      )}
    </section>
  );
}
