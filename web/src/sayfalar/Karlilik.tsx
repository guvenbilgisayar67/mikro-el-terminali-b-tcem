import { useState } from "react";
import { ayBasi, bugun, csvIndir, gunEkle, isoGun, miktar, para, paraTam, qs } from "../api";
import { Cipler, Durum, Kart, oranSinifi, useVeri, yuzde } from "../ortak";

type Satir = { anahtar: string; ad: string; miktar: number; netSatis: number; maliyet: number; kar: number; karOrani: number | null; haricSatis: number };
type Kontrol = { stokKodu: string; urunAdi: string; miktar: number; netSatis: number; birimSatis: number | null; birimMaliyet: number | null; sebep: string };
type Sonuc = { netSatis: number; maliyet: number; kar: number; karOrani: number | null; haricSatis: number; satirlar: Satir[]; kontroller: Kontrol[] };
type Depo = { no: number; ad: string };

type Kirilim = "Anagrup" | "Reyon" | "Marka" | "Tedarikci" | "Urun" | "Depo" | "Gun";
const KIRILIMLAR: [Kirilim, string][] = [["Anagrup", "Ana grup"], ["Reyon", "Reyon"], ["Marka", "Marka"], ["Tedarikci", "Tedarikçi"], ["Urun", "Ürün"], ["Depo", "Mağaza"], ["Gun", "Gün"]];

type Donem = "bugun" | "hafta" | "ay" | "gecenay";
const DONEMLER: [Donem, string][] = [["bugun", "Bugün"], ["hafta", "Bu hafta"], ["ay", "Bu ay"], ["gecenay", "Geçen ay"]];
function donemAraligi(d: Donem): { bas: string; bit: string } {
  const b = bugun();
  const simdi = new Date();
  if (d === "bugun") return { bas: b, bit: b };
  if (d === "hafta") return { bas: gunEkle(b, -((simdi.getDay() + 6) % 7)), bit: b };   // pazartesiden bugüne
  if (d === "ay") return { bas: ayBasi(), bit: b };
  return { bas: isoGun(new Date(simdi.getFullYear(), simdi.getMonth() - 1, 1)), bit: isoGun(new Date(simdi.getFullYear(), simdi.getMonth(), 0)) };
}

/** Tıklanan satırın içine girince hangi kırılıma geçilir ve hangi filtre eklenir. */
type Filtre = { alan: "anagrup" | "reyon" | "marka" | "cari" | "depo" | "gun"; kod: string; ad: string; kirilim: Kirilim };
const ICINE: Partial<Record<Kirilim, { alan: Filtre["alan"]; sonraki: Kirilim }>> = {
  Anagrup: { alan: "anagrup", sonraki: "Urun" }, Reyon: { alan: "reyon", sonraki: "Urun" }, Marka: { alan: "marka", sonraki: "Urun" }, Tedarikci: { alan: "cari", sonraki: "Urun" },
  Depo: { alan: "depo", sonraki: "Anagrup" }, Gun: { alan: "gun", sonraki: "Anagrup" },
};
const FILTRE_ADI: Record<Filtre["alan"], string> = { anagrup: "Ana grup", reyon: "Reyon", marka: "Marka", cari: "Tedarikçi", depo: "Mağaza", gun: "Gün" };

type SiraAlan = "ad" | "miktar" | "netSatis" | "maliyet" | "kar" | "karOrani";

/** Kâr oranı çubuğu: düşük kâr kırmızı, iyi kâr yeşil (%50 kâr = tam çubuk). */
function OranCubugu({ deger }: { deger: number | null }) {
  if (deger == null) return null;
  return <span className="cubuk"><i className={oranSinifi(deger)} style={{ width: `${Math.max(0, Math.min(100, deger * 2))}%` }} /></span>;
}

export default function Karlilik({ depoKilitli }: { depoKilitli: boolean }) {
  const [f, setF] = useState({ ...donemAraligi("ay"), kirilim: "Anagrup" as Kirilim, tur: "Hepsi", depo: "" });
  const [donem, setDonem] = useState<Donem | null>("ay");
  const [kontrolAcik, setKontrolAcik] = useState(false);
  const [filtreler, setFiltreler] = useState<Filtre[]>([]);
  const [sira, setSira] = useState<{ alan: SiraAlan; azalan: boolean } | null>(null);
  const depolar = useVeri<Depo[]>("/api/depolar");
  const fd = (a: Filtre["alan"]) => filtreler.find((x) => x.alan === a)?.kod;
  const gun = fd("gun");
  const sorgu = {
    ...f, bas: gun ?? f.bas, bit: gun ?? f.bit, depo: fd("depo") ?? f.depo,
    anagrup: fd("anagrup"), reyon: fd("reyon"), marka: fd("marka"), cari: fd("cari"), ilk: f.kirilim === "Urun" ? 1000 : undefined,
  };
  const { veri, hata, yukleniyor } = useVeri<Sonuc>(`/api/karlilik?${qs(sorgu)}`);
  const icine = ICINE[f.kirilim];
  function icineGir(r: Satir) {
    if (!icine) return;
    const kod = icine.alan === "gun" ? r.anahtar : r.anahtar || "-";
    setFiltreler([...filtreler.filter((x) => x.alan !== icine.alan), { alan: icine.alan, kod, ad: r.ad, kirilim: f.kirilim }]);
    setF({ ...f, kirilim: icine.sonraki });
    setSira(null);
  }
  function filtreKaldir(i: number) {
    setF({ ...f, kirilim: filtreler[i].kirilim });
    setFiltreler(filtreler.slice(0, i));
    setSira(null);
  }
  function siraDegis(alan: SiraAlan) {
    setSira((s) => (s?.alan === alan ? { alan, azalan: !s.azalan } : { alan, azalan: alan !== "ad" }));
  }
  const satirlar = !veri ? [] : !sira ? veri.satirlar : veri.satirlar.slice().sort((a, b) => {
    const x = a[sira.alan], y = b[sira.alan];
    // Boş değerler (ör. alışı olmayan) her iki yönde de sona gider.
    if (x == null || y == null) return x == null && y == null ? 0 : x == null ? 1 : -1;
    const k = typeof x === "string" ? x.localeCompare(String(y), "tr") : (x as number) - (y as number);
    return sira.azalan ? -k : k;
  });
  const Baslik = ({ alan, ad, sag = true }: { alan: SiraAlan; ad: string; sag?: boolean }) => (
    <th className={(sag ? "s " : "") + "siralanir"} onClick={() => siraDegis(alan)} title="Sıralamak için tıklayın">
      {ad}{sira?.alan === alan ? (sira.azalan ? " ▼" : " ▲") : ""}
    </th>
  );
  const kirilimAdi = KIRILIMLAR.find((k) => k[0] === f.kirilim)?.[1] ?? "";
  // Grafikte en çok kâr getiren 10 satır (gün kırılımında tarih sırası).
  const grafik = veri ? (f.kirilim === "Gun" ? veri.satirlar.slice(-14) : veri.satirlar.slice().sort((a, b) => b.kar - a.kar).slice(0, 10)) : [];
  const enCok = Math.max(...grafik.map((r) => Math.abs(r.kar)), 1);

  return (
    <section>
      <header className="sayfa-baslik">
        <h1>Karlılık analizi</h1>
        <div className="filtre">
          <Cipler<Donem> secenekler={DONEMLER} deger={donem} degisti={(d) => { setDonem(d); setF({ ...f, ...donemAraligi(d) }); }} />
          <input type="date" aria-label="Başlangıç" value={f.bas} onChange={(e) => { setDonem(null); setF({ ...f, bas: e.target.value }); }} />
          <input type="date" aria-label="Bitiş" value={f.bit} onChange={(e) => { setDonem(null); setF({ ...f, bit: e.target.value }); }} />
          {!depoKilitli && (
            <select aria-label="Mağaza" value={f.depo} onChange={(e) => setF({ ...f, depo: e.target.value })}>
              <option value="">Mağaza: Tümü</option>
              {depolar.veri?.map((d) => <option key={d.no} value={d.no}>{d.ad}</option>)}
            </select>
          )}
          <select aria-label="Tür" value={f.tur} onChange={(e) => setF({ ...f, tur: e.target.value })}>
            <option value="Hepsi">Tür: Hepsi</option><option value="Perakende">Perakende (kasa)</option><option value="Toptan">Toptan (fatura)</option>
          </select>
          {veri && (
            <button className="ikincil" onClick={() => csvIndir(`karlilik_${f.kirilim}_${f.bas}_${f.bit}.csv`,
              [kirilimAdi, "Kod", "Miktar", "Net satış", "Maliyet", "Kâr", "Kâr oranı %", "Kâra katılmayan satış"],
              veri.satirlar.map((r) => [r.ad, r.anahtar, r.miktar, r.netSatis, r.maliyet, r.kar, r.karOrani, r.haricSatis]))}>
              Excel'e aktar
            </button>
          )}
        </div>
      </header>
      {filtreler.length > 0 && (
        <div className="filtre-izi">
          <button className="ikincil" onClick={() => filtreKaldir(0)}>← Tümü</button>
          {filtreler.map((x, i) => (
            <span key={x.alan} className="pill mavi">{FILTRE_ADI[x.alan]}: <b>{x.ad}</b>
              <button className="sil" title="Bu filtreyi kaldır" onClick={() => filtreKaldir(i)}>×</button></span>
          ))}
        </div>
      )}
      <Durum hata={hata} yukleniyor={yukleniyor} />
      {veri && (
        <>
          <div className="kartlar">
            <Kart baslik="Net satış (KDV hariç)" deger={`${paraTam(veri.netSatis)} ₺`} alt="iskonto ve iadeler düşülmüş" />
            <Kart baslik="Maliyet (son alış)" deger={`${paraTam(veri.maliyet)} ₺`} alt="satış günündeki son alış fiyatı" />
            <Kart baslik="Brüt kâr" deger={`${paraTam(veri.kar)} ₺`} degerSinif={veri.kar < 0 ? "eksi" : "yesil"} />
            <Kart baslik="Kâr oranı (satışa göre)" deger={yuzde(veri.karOrani)} alt={<OranCubugu deger={veri.karOrani} />} />
          </div>
          {veri.haricSatis !== 0 && (
            <div className="uyari dikkat">
              <span className="pill turuncu">Dikkat</span>
              <span>{paraTam(veri.haricSatis)} ₺ satışın maliyeti bilinmiyor ya da alışı koli / kasa ile girilmiş; kâra katılmadı.</span>
              <button className="ikincil" onClick={() => setKontrolAcik(!kontrolAcik)}>{kontrolAcik ? "Gizle" : `${veri.kontroller.length} ürünü göster`}</button>
            </div>
          )}
          {kontrolAcik && (
            <div className="blok">
              <table className="ic">
                <thead><tr><th>Ürün</th><th>Kod</th><th className="s">Miktar</th><th className="s">Net satış</th><th className="s">Birim satış</th><th className="s">Son alış</th><th>Sebep</th></tr></thead>
                <tbody>
                  {veri.kontroller.map((k) => (
                    <tr key={k.stokKodu}>
                      <td>{k.urunAdi}</td><td>{k.stokKodu}</td><td className="s">{miktar(k.miktar)}</td><td className="s">{para(k.netSatis)}</td>
                      <td className="s">{para(k.birimSatis)}</td><td className="s">{para(k.birimMaliyet)}</td><td className="soluk">{k.sebep}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          <div className="izgara esit">
            <div className="blok">
              <div className="blok-baslik">
                <h3>{f.kirilim === "Gun" ? "Günlere göre kâr" : `${kirilimAdi} bazında kâr`} <small>· {f.kirilim === "Gun" ? "son 14 gün" : "ilk 10"}</small></h3>
                <Cipler<Kirilim> secenekler={KIRILIMLAR} deger={f.kirilim} degisti={(k) => { setF({ ...f, kirilim: k }); setSira(null); }} />
              </div>
              {grafik.length === 0 && <div className="bilgi">Bu dönemde satış yok.</div>}
              <div className="yatay-grafik">
                {grafik.map((r) => (
                  <div className={"yatay-satir" + (icine ? " tiklanir" : "")} key={r.anahtar} title={icine ? `${r.ad} · içine girmek için tıklayın` : r.ad}
                    onClick={() => icineGir(r)}>
                    <b>{r.ad}</b>
                    <span className="cizgi">
                      <i className={r.kar < 0 ? "dusuk" : oranSinifi(r.karOrani)} style={{ width: `${(Math.abs(r.kar) / enCok) * 62}%` }} />
                      <span>{kisaTutar(r.kar)} · {yuzde(r.karOrani)}</span>
                    </span>
                  </div>
                ))}
              </div>
            </div>
            <div className="blok">
              <table>
                <thead><tr><Baslik alan="ad" ad={kirilimAdi} sag={false} /><Baslik alan="miktar" ad="Miktar" /><Baslik alan="netSatis" ad="Net satış" />
                  <Baslik alan="maliyet" ad="Maliyet" /><Baslik alan="kar" ad="Kâr" /><Baslik alan="karOrani" ad="Oran" /><th className="s">Kâr payı</th></tr></thead>
                <tbody>
                  {satirlar.map((r) => (
                    <tr key={r.anahtar} className={icine ? "tiklanir" : ""} onClick={() => icineGir(r)}
                      title={(icine ? "İçine girmek için tıklayın" : "") + (r.haricSatis ? ` · kâra katılmayan satış ${para(r.haricSatis)} ₺` : "")}>
                      <td className="b">{r.ad}{icine && <span className="soluk"> ›</span>}</td><td className="s">{miktar(r.miktar)}</td><td className="s">{paraTam(r.netSatis)}</td><td className="s">{paraTam(r.maliyet)}</td>
                      <td className={"s b" + (r.kar < 0 ? " eksi" : "")}>{paraTam(r.kar)}</td>
                      <td className="s">{r.karOrani != null && <span className={"pill " + (r.karOrani < 10 ? "kirmizi" : r.karOrani < 20 ? "turuncu" : "yesil")}>{yuzde(r.karOrani)}</span>}</td>
                      <td className="s">{veri.kar ? yuzde((r.kar / veri.kar) * 100) : ""}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>
          <p className="not">Satış KDV hariç, iskontolar ve iadeler düşülmüş. Maliyet: ürünün satıldığı gün geçerli son alış fiyatı (iskontolu, KDV hariç). Bir satıra ya da çubuğa tıklayınca içine girilir (ana grup, reyon, marka, tedarikçi → ürünler; mağaza, gün → ana gruplar). Sütun başlıklarına tıklayınca sıralanır.</p>
        </>
      )}
    </section>
  );
}

const kisaTutar = (n: number) => (Math.abs(n) >= 1e6 ? `${(n / 1e6).toLocaleString("tr-TR", { maximumFractionDigits: 2 })} mn ₺` : Math.abs(n) >= 1e4 ? `${paraTam(n / 1000)} bin ₺` : `${paraTam(n)} ₺`);
