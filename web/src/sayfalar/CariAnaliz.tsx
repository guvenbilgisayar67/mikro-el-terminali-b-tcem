import { useState } from "react";
import { ayBasi, bugun, csvIndir, isoGun, miktar, paraTam, qs } from "../api";
import { Cipler, Durum, Kart, useVeri, yuzde } from "../ortak";

type Cari = { cariKod: string; cariAd: string; alis: number; iade: number; arti: number; artiFatura: number; bakiye: number };
type KarSatir = { anahtar: string; ad: string; miktar: number; netSatis: number; maliyet: number; kar: number; karOrani: number | null; haricSatis: number };
type Karlilik = { kar: number; satirlar: KarSatir[] };
type Depo = { no: number; ad: string };
type Satir = Cari & { netSatis: number; kar: number; karOrani: number | null; kazanc: number };
type SiraAlan = "cariAd" | "alis" | "iade" | "netSatis" | "kar" | "karOrani" | "arti" | "kazanc" | "bakiye";
type Donem = "ay" | "gecenay" | "3" | "yil";

const ayOnce = (n: number) => { const d = new Date(); d.setMonth(d.getMonth() - n); return isoGun(d); };
function aralik(d: Donem) {
  const s = new Date();
  if (d === "ay") return { bas: ayBasi(), bit: bugun() };
  if (d === "gecenay") return { bas: isoGun(new Date(s.getFullYear(), s.getMonth() - 1, 1)), bit: isoGun(new Date(s.getFullYear(), s.getMonth(), 0)) };
  if (d === "3") return { bas: ayOnce(3), bit: bugun() };
  return { bas: isoGun(new Date(s.getFullYear(), 0, 1)), bit: bugun() };
}
const bakiyeMetni = (b: number) => `${paraTam(Math.abs(b))} ${b > 0 ? "(B)" : b < 0 ? "(A)" : ""}`;

/** Tedarikçi bazında: alış, iade, ürünlerinin satışından kalan kâr, fiyat farkı faturaları ve bakiye. */
export default function CariAnaliz({ depoKilitli }: { depoKilitli: boolean }) {
  const [donem, setDonem] = useState<Donem | null>("ay");
  const [f, setF] = useState({ ...aralik("ay"), depo: "" });
  const [sira, setSira] = useState<{ alan: SiraAlan; azalan: boolean }>({ alan: "kazanc", azalan: true });
  const [secili, setSecili] = useState<Satir | null>(null);
  const [ara, setAra] = useState("");
  const depolar = useVeri<Depo[]>("/api/depolar");
  const cariler = useVeri<Cari[]>(`/api/cari-analiz?${qs(f)}`);
  const kar = useVeri<Karlilik>(`/api/karlilik?${qs({ ...f, kirilim: "Tedarikci" })}`);
  const urunler = useVeri<Karlilik>(secili ? `/api/karlilik?${qs({ ...f, kirilim: "Urun", cari: secili.cariKod, ilk: 1000 })}` : null);

  const karlar = new Map((kar.veri?.satirlar ?? []).map((k) => [k.anahtar, k]));
  const a = ara.trim().toLocaleLowerCase("tr-TR");
  const satirlar: Satir[] = (cariler.veri ?? [])
    .map((c) => {
      const k = karlar.get(c.cariKod);
      return { ...c, netSatis: k?.netSatis ?? 0, kar: k?.kar ?? 0, karOrani: k?.karOrani ?? null, kazanc: (k?.kar ?? 0) + c.arti };
    })
    .filter((s) => !a || s.cariAd.toLocaleLowerCase("tr-TR").includes(a) || s.cariKod.includes(a))
    .sort((x, y) => {
      const p = x[sira.alan], q = y[sira.alan];
      if (p == null || q == null) return p == null && q == null ? 0 : p == null ? 1 : -1;
      const k = typeof p === "string" ? p.localeCompare(String(q), "tr") : (p as number) - (q as number);
      return sira.azalan ? -k : k;
    });
  const top = (g: (s: Satir) => number) => satirlar.reduce((t, s) => t + g(s), 0);
  const Baslik = ({ alan, ad, sag = true, ipucu }: { alan: SiraAlan; ad: string; sag?: boolean; ipucu?: string }) => (
    <th className={(sag ? "s " : "") + "siralanir"} title={ipucu ?? "Sıralamak için tıklayın"}
      onClick={() => setSira((s) => (s.alan === alan ? { alan, azalan: !s.azalan } : { alan, azalan: alan !== "cariAd" }))}>
      {ad}{sira.alan === alan ? (sira.azalan ? " ▼" : " ▲") : ""}
    </th>
  );

  return (
    <section>
      <header className="sayfa-baslik">
        <h1>Cari analiz</h1>
        <div className="filtre">
          <Cipler<Donem> secenekler={[["ay", "Bu ay"], ["gecenay", "Geçen ay"], ["3", "Son 3 ay"], ["yil", "Bu yıl"]]} deger={donem}
            degisti={(d) => { setDonem(d); setF({ ...f, ...aralik(d) }); setSecili(null); }} />
          <input type="date" aria-label="Başlangıç" value={f.bas} onChange={(e) => { setDonem(null); setF({ ...f, bas: e.target.value }); }} />
          <input type="date" aria-label="Bitiş" value={f.bit} max={bugun()} onChange={(e) => { setDonem(null); setF({ ...f, bit: e.target.value }); }} />
          {!depoKilitli && (
            <select aria-label="Mağaza" value={f.depo} onChange={(e) => setF({ ...f, depo: e.target.value })}>
              <option value="">Mağaza: Tümü</option>
              {depolar.veri?.map((d) => <option key={d.no} value={d.no}>{d.ad}</option>)}
            </select>
          )}
          <input placeholder="Tedarikçi ara" value={ara} onChange={(e) => setAra(e.target.value)} />
          {!!satirlar.length && (
            <button className="ikincil" onClick={() => csvIndir(`cari_analiz_${f.bas}_${f.bit}.csv`,
              ["Cari kodu", "Tedarikçi", "Alış", "İade", "Ürünlerinin satışı", "Kâr", "Kâr oranı %", "Fiyat farkı faturaları", "Toplam kazanç", "Bakiye"],
              satirlar.map((s) => [s.cariKod, s.cariAd, s.alis, s.iade, s.netSatis, s.kar, s.karOrani, s.arti, s.kazanc, s.bakiye]))}>
              Excel'e aktar
            </button>
          )}
        </div>
      </header>
      <p className="not">
        Her tedarikçi için dönemde ondan yapılan alış ve iade, ürünlerinin (son alışı ondan olan ürünler) satışından kalan brüt kâr ve
        firmaya kestiğimiz fiyat farkı faturaları. <b>Toplam kazanç</b> = kâr + fiyat farkı. Bakiye bugünkü cari bakiyedir: (A) firmaya borcumuz,
        (B) firmanın bize borcu. Tutarlar KDV hariç. Ürünlerini görmek için satıra tıklayın.
      </p>
      <Durum hata={cariler.hata ?? kar.hata} yukleniyor={cariler.yukleniyor || kar.yukleniyor} />
      {cariler.veri && kar.veri && (
        <>
          <div className="kartlar">
            <Kart baslik="Alış" deger={`${paraTam(top((s) => s.alis))} ₺`} alt={`iade ${paraTam(top((s) => s.iade))} ₺`} />
            <Kart baslik="Ürünlerinden kâr" deger={`${paraTam(top((s) => s.kar))} ₺`} degerSinif="yesil" alt={`satış ${paraTam(top((s) => s.netSatis))} ₺`} />
            <Kart baslik="Fiyat farkı faturaları" deger={`${paraTam(top((s) => s.arti))} ₺`} />
            <Kart baslik="Toplam kazanç" deger={`${paraTam(top((s) => s.kazanc))} ₺`} degerSinif="yesil" />
          </div>
          <table>
            <thead>
              <tr>
                <Baslik alan="cariAd" ad="Tedarikçi" sag={false} /><Baslik alan="alis" ad="Alış" /><Baslik alan="iade" ad="İade" />
                <Baslik alan="netSatis" ad="Ürünlerinin satışı" /><Baslik alan="kar" ad="Kâr" /><Baslik alan="karOrani" ad="Oran" />
                <Baslik alan="arti" ad="Fiyat farkı" ipucu="Firmaya kestiğimiz fiyat farkı faturaları (F.FARKI)" />
                <Baslik alan="kazanc" ad="Toplam kazanç" /><Baslik alan="bakiye" ad="Bakiye" />
              </tr>
            </thead>
            <tbody>
              {satirlar.map((s) => [
                <tr key={s.cariKod} className={"tiklanir" + (secili?.cariKod === s.cariKod ? " secili" : "")}
                  onClick={() => setSecili(secili?.cariKod === s.cariKod ? null : s)}>
                  <td className="b">{s.cariAd}<br /><small className="not">{s.cariKod}</small></td>
                  <td className="s">{paraTam(s.alis)}</td>
                  <td className="s">{s.iade ? paraTam(s.iade) : ""}</td>
                  <td className="s">{paraTam(s.netSatis)}</td>
                  <td className={"s b" + (s.kar < 0 ? " eksi" : "")}>{paraTam(s.kar)}</td>
                  <td className="s">{s.karOrani != null && <span className={"pill " + (s.karOrani < 10 ? "kirmizi" : s.karOrani < 20 ? "turuncu" : "yesil")}>{yuzde(s.karOrani)}</span>}</td>
                  <td className="s">{s.arti ? <>{paraTam(s.arti)}<br /><small className="not">{s.artiFatura} fatura</small></> : ""}</td>
                  <td className={"s b" + (s.kazanc < 0 ? " eksi" : "")}>{paraTam(s.kazanc)}</td>
                  <td className={"s" + (s.bakiye < 0 ? " eksi" : "")}>{bakiyeMetni(s.bakiye)}</td>
                </tr>,
                secili?.cariKod === s.cariKod && (
                  <tr key={s.cariKod + "-ic"} className="alt-satir">
                    <td colSpan={9}>
                      <Durum hata={urunler.hata} yukleniyor={urunler.yukleniyor} />
                      {urunler.veri && (urunler.veri.satirlar.length === 0 ? <p className="not">Bu dönemde ürünlerinden satış yok.</p> : (
                        <table className="ic">
                          <thead><tr><th>Ürün</th><th className="s">Miktar</th><th className="s">Net satış</th><th className="s">Maliyet</th><th className="s">Kâr</th><th className="s">Oran</th></tr></thead>
                          <tbody>
                            {urunler.veri.satirlar.map((u) => (
                              <tr key={u.anahtar}>
                                <td>{u.ad}<br /><small className="not">{u.anahtar}</small></td><td className="s">{miktar(u.miktar)}</td>
                                <td className="s">{paraTam(u.netSatis)}</td><td className="s">{paraTam(u.maliyet)}</td>
                                <td className={"s b" + (u.kar < 0 ? " eksi" : "")}>{paraTam(u.kar)}</td><td className="s">{yuzde(u.karOrani)}</td>
                              </tr>
                            ))}
                          </tbody>
                        </table>
                      ))}
                    </td>
                  </tr>
                ),
              ])}
            </tbody>
          </table>
        </>
      )}
    </section>
  );
}
