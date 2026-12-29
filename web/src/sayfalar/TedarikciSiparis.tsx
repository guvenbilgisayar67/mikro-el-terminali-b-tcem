import { Fragment, useEffect, useMemo, useRef, useState } from "react";
import { api, bugun, csvIndir, isoGun, miktar, para, qs, sayiOku, tarih } from "../api";
import { Alan, CariOzet, CariSec, Depo, Mesaj, MesajKutusu, useVeri, YazmaDurumu } from "../ortak";

type DepoSatiri = { depo: number; stok: number; acik: number; satis7: number; satis30: number; satisGecmis: number; gunluk: number; oneri: number };
type Urun = {
  kod: string; ad: string; birim: string; barkod: string; koliIci: number; sonAlisFiyat: number; sonAlisTarih: string | null;
  depolar: DepoSatiri[];
};
type Sonuc = { tur: string; seri: string; sira: number; satirSayisi: number; tutar: number };
type TopluSonuc = { kaydedilen: Sonuc[]; hatalar: string[]; epostaGonderildi: string | null; epostaHatasi: string | null };

const n = (s: string | undefined) => (s ? sayiOku(s) || 0 : 0);
const yarin = () => { const d = new Date(); d.setDate(d.getDate() + 1); return isoGun(d); };
/** Sipariş girişi: koli içi biliniyorsa koli, değilse adet. */
const koliMi = (koliIci: number) => koliIci > 1;
const adet = (girilen: number, koliIci: number) => (koliMi(koliIci) ? girilen * koliIci : girilen);
const ilkDeger = (oneri: number, koliIci: number) => (oneri <= 0 ? "" : koliMi(koliIci) ? String(Math.ceil(oneri / koliIci - 0.0001)) : String(Math.ceil(oneri)));

/**
 * Tedarikçiye sipariş: tedarikçi ve mağazalar seçilir, yalnız o tedarikçinin ürünleri gelir.
 * Her mağaza için stok, haftalık / aylık satış ve öneri yan yana; sipariş koli ile girilir, Mikro'ya adet yazılır.
 */
export default function TedarikciSiparis({ depoNo, gonderildi }: { depoNo: number | null; gonderildi: () => void }) {
  const depoListesi = useVeri<Depo[]>("/api/depolar");
  const [cari, setCari] = useState<CariOzet | null>(null);
  const [secili, setSecili] = useState<number[]>(depoNo != null ? [depoNo] : []);
  const [gecmis, setGecmis] = useState("28");
  const [gun, setGun] = useState("7");
  const [stokHaric, setStokHaric] = useState(false);
  const [urunler, setUrunler] = useState<Urun[] | null>(null);
  const [hesapDepolari, setHesapDepolari] = useState<number[]>([]);
  const [koli, setKoli] = useState<Record<string, string>>({});
  const [siparis, setSiparis] = useState<Record<string, string>>({}); // anahtar: depo|kod
  const [ara, setAra] = useState("");
  const [yalnizOneri, setYalnizOneri] = useState(false);
  const [hesaplaniyor, setHesaplaniyor] = useState(false);
  const [mesaj, setMesaj] = useState<Mesaj>(null);
  const [teslim, setTeslim] = useState(yarin());
  const [belgeNo, setBelgeNo] = useState("");
  const [eposta, setEposta] = useState("");
  const [not, setNot] = useState("");
  const [epostaHazir, setEpostaHazir] = useState(true);
  const [kaydediliyor, setKaydediliyor] = useState(false);

  const depolar = useMemo(() => (depoNo != null ? (depoListesi.veri ?? []).filter((d) => d.no === depoNo) : depoListesi.veri ?? []), [depoListesi.veri, depoNo]);
  const depoAdi = (no: number) => depolar.find((d) => d.no === no)?.ad.trim() ?? `Depo ${no}`;
  const hepsi = depolar.length > 0 && depolar.every((d) => secili.includes(d.no));

  useEffect(() => {
    setUrunler(null);
    setEposta("");
    if (!cari) return;
    api.get<{ eposta: string; epostaHazir: boolean }>(`/api/siparis/cari/iletisim?${qs({ cari: cari.kod })}`)
      .then((r) => { setEposta(r.eposta ?? ""); setEpostaHazir(r.epostaHazir); })
      .catch(() => {});
  }, [cari]);

  async function hesapla() {
    if (!cari || secili.length === 0) return;
    setHesaplaniyor(true);
    setMesaj(null);
    try {
      const sirali = [...secili].sort((a, b) => a - b);
      const l = await api.get<Urun[]>(`/api/siparis/cari/oneri?${qs({ cari: cari.kod, depolar: sirali.join(","), gecmis: n(gecmis), gun: n(gun), stokHaric: stokHaric ? "true" : null })}`);
      const k: Record<string, string> = {};
      const s: Record<string, string> = {};
      for (const u of l) {
        k[u.kod] = u.koliIci > 0 ? String(u.koliIci) : "";
        for (const d of u.depolar) s[`${d.depo}|${u.kod}`] = ilkDeger(d.oneri, u.koliIci);
      }
      setKoli(k);
      setSiparis(s);
      setUrunler(l);
      setHesapDepolari(sirali);
      if (l.length === 0) setMesaj({ tur: "bilgi", metin: "Bu tedarikçiden son bir yılda alınan (ya da stok kartında satıcısı bu cari olan) aktif ürün bulunamadı." });
    } catch (err) {
      setMesaj({ tur: "hata", metin: (err as Error).message });
    }
    setHesaplaniyor(false);
  }

  // Koli içi değişince girilen koli sayısı aynı kalır, adet yeniden hesaplanır.
  const koliIci = (kod: string) => n(koli[kod]);
  const girilen = (d: number, kod: string) => n(siparis[`${d}|${kod}`]);
  const depoAdet = (d: number, u: Urun) => adet(girilen(d, u.kod), koliIci(u.kod));

  const gorunen = useMemo(() => {
    if (!urunler) return [];
    const a = ara.trim().toLocaleLowerCase("tr-TR");
    return urunler.filter((u) =>
      (!a || u.ad.toLocaleLowerCase("tr-TR").includes(a) || u.kod.toLocaleLowerCase("tr-TR").includes(a) || u.barkod.includes(a)) &&
      (!yalnizOneri || u.depolar.some((d) => d.oneri > 0 || girilen(d.depo, u.kod) > 0)));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [urunler, ara, yalnizOneri, siparis]);

  const ozet = useMemo(() => {
    const m = new Map<number, { kalem: number; koli: number; adet: number; tutar: number }>();
    for (const d of hesapDepolari) m.set(d, { kalem: 0, koli: 0, adet: 0, tutar: 0 });
    for (const u of urunler ?? [])
      for (const d of hesapDepolari) {
        const g = girilen(d, u.kod);
        if (g <= 0) continue;
        const o = m.get(d)!;
        const a = adet(g, koliIci(u.kod));
        o.kalem++;
        if (koliMi(koliIci(u.kod))) o.koli += g;
        o.adet += a;
        o.tutar += a * u.sonAlisFiyat;
      }
    return m;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [urunler, siparis, koli, hesapDepolari]);
  const toplamKalem = [...ozet.values()].reduce((t, o) => t + o.kalem, 0);
  const toplamTutar = [...ozet.values()].reduce((t, o) => t + o.tutar, 0);

  function excel() {
    if (!urunler || !cari) return;
    const b = ["Stok kodu", "Barkod", "Ürün", "Birim", "Koli içi", "Son alış fiyatı"];
    for (const d of hesapDepolari) b.push(...["Stok", "Açık sipariş", "Haftalık satış", "Aylık satış", "Öneri (adet)", "Sipariş (koli)", "Sipariş (adet)"].map((x) => `${depoAdi(d)} ${x}`));
    b.push("Toplam sipariş (adet)");
    const satirlar = gorunen.map((u) => {
      const r: (string | number)[] = [u.kod, u.barkod, u.ad, u.birim, koliIci(u.kod) || "", u.sonAlisFiyat || ""];
      let t = 0;
      for (const d of hesapDepolari) {
        const x = u.depolar.find((y) => y.depo === d)!;
        const a = depoAdet(d, u);
        t += a;
        r.push(x.stok, x.acik, x.satis7, x.satis30, x.oneri, koliMi(koliIci(u.kod)) ? girilen(d, u.kod) || "" : "", a || "");
      }
      r.push(t || "");
      return r;
    });
    csvIndir(`siparis_${cari.kod}_${bugun()}.csv`, b, satirlar);
  }

  async function kaydet(mail: boolean) {
    if (!cari || !urunler) return;
    if (mail && !eposta.trim()) { setMesaj({ tur: "hata", metin: "E-posta adresini yazın." }); return; }
    const govde = {
      cariKod: cari.kod, teslimTarihi: teslim, belgeNo: belgeNo || null,
      koliler: urunler.filter((u) => n(koli[u.kod]) !== u.koliIci && n(koli[u.kod]) > 0).map((u) => ({ stokKodu: u.kod, koliIci: n(koli[u.kod]) })),
      siparisler: hesapDepolari.map((d) => ({
        depo: d,
        satirlar: urunler.filter((u) => girilen(d, u.kod) > 0).map((u) => ({ urun: u.kod, miktar: depoAdet(d, u), birimFiyat: u.sonAlisFiyat > 0 ? u.sonAlisFiyat : null })),
      })).filter((s) => s.satirlar.length > 0),
      eposta: mail ? eposta.trim() : null, not: mail && not.trim() ? not.trim() : null,
    };
    setKaydediliyor(true);
    setMesaj(null);
    try {
      const r = await api.post<TopluSonuc>("/api/siparis/cari", govde);
      const parcalar: string[] = [];
      if (r.kaydedilen.length) parcalar.push(`Mikro'ya kaydedildi: ${r.kaydedilen.map((k) => `${k.seri} ${k.sira} (${k.satirSayisi} kalem)`).join(", ")}.`);
      if (r.epostaGonderildi) parcalar.push(`Sipariş ${r.epostaGonderildi} adresine gönderildi.`);
      if (r.epostaHatasi) parcalar.push(`E-posta gönderilemedi: ${r.epostaHatasi} "Verilen siparişler" sekmesinden yeniden gönderebilirsiniz.`);
      if (r.hatalar.length) parcalar.push(`Kaydedilemeyen: ${r.hatalar.join(" · ")}`);
      setMesaj({ tur: r.hatalar.length || r.epostaHatasi ? "hata" : "bilgi", metin: parcalar.join(" ") });
      // Kaydedilen mağazaların miktarlarını temizle (hata alanlar ekranda kalır).
      const kaydedilenDepolar = new Set(govde.siparisler.map((s) => s.depo).filter((d) => !r.hatalar.some((h) => h.startsWith(`Depo ${d}:`))));
      setSiparis((eski) => Object.fromEntries(Object.entries(eski).filter(([k]) => !kaydedilenDepolar.has(+k.split("|")[0]))));
      if (r.kaydedilen.length && !r.hatalar.length && !r.epostaHatasi) setBelgeNo("");
    } catch (err) {
      setMesaj({ tur: "hata", metin: (err as Error).message });
    }
    setKaydediliyor(false);
  }

  // Koli içi değişince girilen miktar adet olarak korunur: 24 adet yazılıyken koli içi 12 yapılırsa 2 koli olur.
  function koliDegis(kod: string, v: string) {
    const eski = koliIci(kod), yeni = n(v);
    setKoli((k) => ({ ...k, [kod]: v }));
    if (koliMi(eski) === koliMi(yeni) && (!koliMi(yeni) || eski === yeni)) return;
    setSiparis((e) => {
      const s = { ...e };
      for (const d of hesapDepolari) {
        const a = adet(n(e[`${d}|${kod}`]), eski);
        if (a > 0) s[`${d}|${kod}`] = koliMi(yeni) ? String(Math.ceil(a / yeni - 0.0001)) : String(a);
      }
      return s;
    });
  }
  // Geniş tabloda yatay kaydırma çubuğu hem üstte hem altta; ikisi birlikte kayar.
  const ustRef = useRef<HTMLDivElement>(null), altRef = useRef<HTMLDivElement>(null), tabloRef = useRef<HTMLTableElement>(null);
  const [genislik, setGenislik] = useState(0);
  useEffect(() => {
    const t = tabloRef.current;
    if (!t) return;
    const g = new ResizeObserver(() => setGenislik(t.scrollWidth));
    g.observe(t);
    return () => g.disconnect();
  }, [urunler, hesapDepolari]);
  function kaydir(kaynak: "ust" | "alt") {
    const u = ustRef.current, a = altRef.current;
    if (!u || !a) return;
    if (kaynak === "ust") { if (a.scrollLeft !== u.scrollLeft) a.scrollLeft = u.scrollLeft; }
    else if (u.scrollLeft !== a.scrollLeft) u.scrollLeft = a.scrollLeft;
  }

  const degistir = (d: number, kod: string, v: string) => setSiparis((e) => ({ ...e, [`${d}|${kod}`]: v }));
  const depoSec = (no: number, acik: boolean) => setSecili((e) => (acik ? [...new Set([...e, no])] : e.filter((x) => x !== no)));

  return (
    <>
      <YazmaDurumu />
      <p className="not">
        Önce tedarikçiyi ve mağazaları seçin; yalnız bu tedarikçiden son bir yılda alınan ürünler gelir. Haftalık satış son 7 gün, aylık satış son 30 günün
        net satışıdır (iadeler düşülür). Öneri: son günlerin günlük ortalaması × kaç günlük sipariş, eksi stok ve açık sipariş. Koli içi yazılan üründe
        sipariş koli olarak girilir, Mikro'ya adet yazılır; koli içi bir kez yazılınca sonraki siparişlerde hatırlanır.
      </p>
      <div className="filtre">
        <CariSec deger={cari} degisti={setCari} etiket="Tedarikçi" />
        <Alan etiket="Son kaç günün satışı (öneri için)"><input className="adet" inputMode="numeric" value={gecmis} onChange={(e) => setGecmis(e.target.value)} /></Alan>
        <Alan etiket="Kaç günlük sipariş"><input className="adet" inputMode="numeric" value={gun} onChange={(e) => setGun(e.target.value)} /></Alan>
        <label className="secim" title="Mikro'daki stok yanlışsa: öneri yalnız satışa göre, stok düşülmeden hesaplanır (açık sipariş yine düşülür)">
          <input type="checkbox" checked={stokHaric} onChange={(e) => { setStokHaric(e.target.checked); setUrunler(null); }} /> Stoğu dikkate alma (yalnız satışa göre)
        </label>
      </div>
      <div className="filtre depo-secim">
        <span className="etiket">Mağazalar:</span>
        {depolar.length > 1 && (
          <label className="secim"><input type="checkbox" checked={hepsi} onChange={(e) => setSecili(e.target.checked ? depolar.map((d) => d.no) : [])} /> <b>Hepsi</b></label>
        )}
        {depolar.map((d) => (
          <label key={d.no} className="secim"><input type="checkbox" checked={secili.includes(d.no)} disabled={depoNo != null} onChange={(e) => depoSec(d.no, e.target.checked)} /> {d.ad.trim()}</label>
        ))}
        <button disabled={!cari || secili.length === 0 || hesaplaniyor} onClick={hesapla}>{hesaplaniyor ? "Hesaplanıyor…" : "Ürünleri getir"}</button>
      </div>
      <MesajKutusu mesaj={mesaj} />

      {urunler && urunler.length > 0 && (
        <>
          <div className="filtre">
            <Alan etiket="Ürün ara"><input value={ara} onChange={(e) => setAra(e.target.value)} placeholder="ad, kod ya da barkod" /></Alan>
            <label className="secim"><input type="checkbox" checked={yalnizOneri} onChange={(e) => setYalnizOneri(e.target.checked)} /> Yalnız önerisi ya da siparişi olanlar</label>
            <span className="not">{gorunen.length} / {urunler.length} ürün</span>
            <button className="ikincil" onClick={excel}>Excel'e aktar</button>
          </div>
          <div className="ust-kaydirma" ref={ustRef} onScroll={() => kaydir("ust")}><div style={{ width: genislik }} /></div>
          <div className="tablo-kaydir" ref={altRef} onScroll={() => kaydir("alt")}>
            <table className="tedarikci-tablo" ref={tabloRef}>
              <thead>
                <tr>
                  <th rowSpan={2} className="urun-hucre">Ürün</th>
                  <th rowSpan={2} className="s" title="Bir kolide kaç adet var">Koli içi</th>
                  <th rowSpan={2} className="s">Son alış</th>
                  {hesapDepolari.map((d) => <th key={d} colSpan={5} className="depo-baslik">{depoAdi(d)}</th>)}
                  {hesapDepolari.length > 1 && <th rowSpan={2} className="s">Toplam</th>}
                </tr>
                <tr>
                  {hesapDepolari.map((d) => (
                    <Fragment key={d}>
                      <th className="s depo-ilk" title="Depodaki stok (açık sipariş altta)">Stok</th>
                      <th className="s" title="Son 7 günün net satışı">Haftalık</th>
                      <th className="s" title="Son 30 günün net satışı">Aylık</th>
                      <th className="s" title="Önerilen adet">Öneri</th>
                      <th className="s">Sipariş</th>
                    </Fragment>
                  ))}
                </tr>
              </thead>
              <tbody>
                {gorunen.map((u) => {
                  const ki = koliIci(u.kod);
                  const toplam = hesapDepolari.reduce((t, d) => t + depoAdet(d, u), 0);
                  return (
                    <tr key={u.kod}>
                      <td className="urun-hucre">{u.ad}<br /><small className="not">{u.barkod}</small></td>
                      <td className="s"><input className="adet dar" inputMode="decimal" value={koli[u.kod] ?? ""} placeholder="—" onChange={(e) => koliDegis(u.kod, e.target.value)} /></td>
                      <td className="s">{u.sonAlisFiyat ? para(u.sonAlisFiyat) : ""}<br /><small className="not">{u.sonAlisTarih ? tarih(u.sonAlisTarih) : ""}</small></td>
                      {hesapDepolari.map((d) => {
                        const x = u.depolar.find((y) => y.depo === d)!;
                        const a = depoAdet(d, u);
                        return (
                          <Fragment key={d}>
                            <td className={"s depo-ilk" + (x.stok < 0 ? " eksi" : "")}>{miktar(x.stok)}{x.acik > 0 && <><br /><small className="not" title="Açık sipariş">+{miktar(x.acik)} yolda</small></>}</td>
                            <td className="s">{miktar(x.satis7)}</td>
                            <td className="s">{miktar(x.satis30)}</td>
                            <td className="s">{x.oneri > 0 ? miktar(x.oneri) : ""}{x.oneri > 0 && koliMi(ki) && <><br /><small className="not">{miktar(Math.ceil(x.oneri / ki - 0.0001))} koli</small></>}</td>
                            <td className="s">
                              <input className="adet dar" inputMode="decimal" value={siparis[`${d}|${u.kod}`] ?? ""} onChange={(e) => degistir(d, u.kod, e.target.value)} />
                              <br /><small className="not">{koliMi(ki) ? (a > 0 ? `koli = ${miktar(a)} ${u.birim}` : "koli") : u.birim}</small>
                            </td>
                          </Fragment>
                        );
                      })}
                      {hesapDepolari.length > 1 && <td className="s">{toplam > 0 ? <b>{miktar(toplam)}</b> : ""}</td>}
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>

          <div className="blok" style={{ marginTop: 12 }}>
            <table className="ic">
              <thead><tr><th>Mağaza</th><th className="s">Kalem</th><th className="s">Koli</th><th className="s">Adet</th><th className="s">Tutar (son alış, KDV hariç)</th></tr></thead>
              <tbody>
                {hesapDepolari.map((d) => {
                  const o = ozet.get(d)!;
                  return <tr key={d}><td>{depoAdi(d)}</td><td className="s">{o.kalem}</td><td className="s">{o.koli ? miktar(o.koli) : ""}</td><td className="s">{miktar(o.adet)}</td><td className="s">{para(o.tutar)}</td></tr>;
                })}
              </tbody>
            </table>
            <p className="not">Her mağaza için ayrı sipariş evrakı açılır (mağazanın serisiyle). E-postada tek mesaj gider, her mağazanın siparişi ayrı PDF ektir.</p>
            <div className="filtre">
              <Alan etiket="Teslim tarihi"><input type="date" value={teslim} min={bugun()} onChange={(e) => setTeslim(e.target.value)} /></Alan>
              <Alan etiket="Belge no (isteğe bağlı)"><input className="kisa" value={belgeNo} onChange={(e) => setBelgeNo(e.target.value)} /></Alan>
              <Alan etiket="Tedarikçinin e-postası"><input type="email" value={eposta} onChange={(e) => setEposta(e.target.value)} placeholder="siparis@firma.com" /></Alan>
              <Alan etiket="E-postaya not (isteğe bağlı)"><input value={not} onChange={(e) => setNot(e.target.value)} /></Alan>
            </div>
            {!epostaHazir && <div className="uyari hata">E-posta sunucusu ayarlanmamış (appsettings.json, Eposta bölümü); şimdilik yalnız kaydedebilirsiniz.</div>}
            <div className="kaydet">
              <span>{toplamKalem} satır{toplamTutar > 0 ? `, yaklaşık ${para(toplamTutar)} TL` : ""}</span>
              <button className="ikincil" onClick={gonderildi}>Verilen siparişler</button>
              <button className="ikincil" disabled={kaydediliyor || toplamKalem === 0} onClick={() => kaydet(false)}>{kaydediliyor ? "Kaydediliyor…" : "Kaydet"}</button>
              <button disabled={kaydediliyor || toplamKalem === 0 || !epostaHazir || !eposta.trim()} onClick={() => kaydet(true)}>{kaydediliyor ? "Kaydediliyor…" : "Kaydet ve mail at"}</button>
            </div>
          </div>
        </>
      )}
    </>
  );
}
