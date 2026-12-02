import { useMemo, useState } from "react";
import { api, bugun, saat, tarih } from "../api";
import { Alan, Depo, Durum, Mesaj, MesajKutusu, useVeri } from "../ortak";

type SayimOzet = { id: number; depoNo: number; durum: number; satirSayisi: number; atananSayisi: number; gonderimZamani: string | null; girisFisi: string | null; cikisFisi: string | null };
type Atama = { id: number; ad: string; tarih: string; olusturan: string; zaman: string; urunSayisi: number; sayimlar: SayimOzet[] };
type Urun = [barkod: string, kod: string, ad: string, birim: string];

const DURUM = ["Sayılıyor", "Onay bekliyor", "Mikro'ya işlendi", "İptal", "İşleniyor"];

/**
 * Kontrollü sayım: merkez sayılacak ürünleri seçip mağazalara atar. Her mağazaya ayrı sayım açılır; mağaza yalnız bu ürünleri okutabilir,
 * rafta olmayana 0 girer ve liste tamamlanmadan gönderemez. Onayda yalnız bu ürünlerin stoğu Mikro'da eşitlenir.
 */
export default function SayimAtama({ ac }: { ac: (sayimId: number) => void }) {
  const atamalar = useVeri<Atama[]>("/api/sayim/atama");
  const depolar = useVeri<Depo[]>("/api/depolar");
  const [urunler, setUrunler] = useState<Urun[] | null>(null);
  const [ad, setAd] = useState("");
  const [gun, setGun] = useState(bugun());
  const [secilen, setSecilen] = useState<Urun[]>([]);
  const [magazalar, setMagazalar] = useState<number[]>([]);
  const [ara, setAra] = useState("");
  const [yapistir, setYapistir] = useState("");
  const [mesaj, setMesaj] = useState<Mesaj>(null);
  const [bekle, setBekle] = useState(false);

  async function urunleriYukle() {
    if (urunler) return urunler;
    const l = await api.get<Urun[]>("/api/sayim/urunler");
    setUrunler(l);
    return l;
  }

  const a_ = ara.trim().toLocaleUpperCase("tr-TR");
  const bulunan = useMemo(() => {
    if (!urunler || a_.length < 2) return [];
    const gorulen = new Set<string>();
    return urunler.filter((u) => {
      if (gorulen.has(u[1]) || !`${u[0]} ${u[1]} ${u[2]}`.toLocaleUpperCase("tr-TR").includes(a_)) return false;
      gorulen.add(u[1]);
      return true;
    }).slice(0, 30);
  }, [urunler, a_]);

  function ekle(u: Urun) {
    setSecilen((s) => (s.some((x) => x[1] === u[1]) ? s : [...s, u]));
  }

  // Bir satıra bir barkod ya da stok kodu (Excel'den kopyalanan sütun da olur).
  async function listeEkle() {
    const l = await urunleriYukle();
    const kodlar = yapistir.split(/[\r\n\t;,]+/).map((x) => x.trim()).filter(Boolean);
    const bulunamayan: string[] = [];
    for (const k of kodlar) {
      const u = l.find((x) => x[0] === k || x[1] === k);
      if (u) ekle(u); else bulunamayan.push(k);
    }
    setYapistir("");
    setMesaj(bulunamayan.length
      ? { tur: "hata", metin: `Bulunamadı (${bulunamayan.length}): ${bulunamayan.slice(0, 10).join(", ")}${bulunamayan.length > 10 ? "…" : ""}` }
      : { tur: "bilgi", metin: `${kodlar.length} ürün eklendi.` });
  }

  async function ata() {
    if (!confirm(`${secilen.length} ürün, ${magazalar.length} mağazaya kontrollü sayım olarak atansın mı?`)) return;
    setBekle(true);
    try {
      const r = await api.post<{ id: number; urunSayisi: number; sayimSayisi: number }>("/api/sayim/atama",
        { ad, tarih: gun, urunler: secilen.map((u) => u[1]), depolar: magazalar });
      setMesaj({ tur: "bilgi", metin: `Atandı: ${r.urunSayisi} ürün, ${r.sayimSayisi} mağaza. Mağazalar terminalde Sayım › Kontrollü sayım'dan sayacak.` });
      setSecilen([]); setMagazalar([]); setAd("");
      atamalar.yenile();
    } catch (err) {
      setMesaj({ tur: "hata", metin: (err as Error).message });
    }
    setBekle(false);
  }

  const depoAdi = (n: number) => depolar.veri?.find((d) => d.no === n)?.ad.trim() ?? `Depo ${n}`;

  return (
    <>
      <p className="not">
        Sayılacak ürünleri ekleyin, mağazaları işaretleyin. Mağaza terminalde yalnız bu ürünleri sayabilir; rafta olmayana 0 girer ve listenin tamamı
        sayılmadan merkeze gönderemez. Onayınızla Mikro'da yalnız bu ürünlerin stoğu sayılan miktara eşitlenir.
      </p>
      <div className="blok">
        <div className="filtre">
          <Alan etiket="Sayım adı"><input value={ad} onChange={(e) => setAd(e.target.value)} placeholder="örn. Deterjan reyonu kontrol" /></Alan>
          <Alan etiket="Sayım tarihi"><input type="date" value={gun} max={bugun()} onChange={(e) => setGun(e.target.value)} /></Alan>
        </div>
        <div className="filtre">
          <Alan etiket="Ürün ara (ad, barkod, kod)">
            <input value={ara} onFocus={() => urunleriYukle().catch((e) => setMesaj({ tur: "hata", metin: (e as Error).message }))} onChange={(e) => setAra(e.target.value)} />
          </Alan>
          <Alan etiket="Ya da listeyi yapıştırın (her satıra bir barkod / kod)">
            <textarea rows={2} value={yapistir} onChange={(e) => setYapistir(e.target.value)} />
          </Alan>
          <button className="ikincil" disabled={!yapistir.trim()} onClick={listeEkle}>Listeyi ekle</button>
        </div>
        {a_.length >= 2 && (
          <table>
            <tbody>
              {!urunler && <tr><td className="bos">Ürünler yükleniyor…</td></tr>}
              {urunler && bulunan.length === 0 && <tr><td className="bos">Bulunamadı.</td></tr>}
              {bulunan.map((u) => (
                <tr key={u[1]} className="tiklanir" onClick={() => ekle(u)}>
                  <td>{u[2]}</td><td>{u[0]}</td><td>{u[1]}</td><td>{secilen.some((x) => x[1] === u[1]) ? "✓ eklendi" : "+ ekle"}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
        <h3>Sayılacak ürünler ({secilen.length})</h3>
        <table>
          <thead><tr><th>Ürün</th><th>Barkod</th><th>Stok kodu</th><th>Birim</th><th></th></tr></thead>
          <tbody>
            {secilen.length === 0 && <tr><td colSpan={5} className="bos">Henüz ürün eklenmedi.</td></tr>}
            {secilen.map((u) => (
              <tr key={u[1]}>
                <td>{u[2]}</td><td>{u[0]}</td><td>{u[1]}</td><td>{u[3]}</td>
                <td><button className="ikincil" onClick={() => setSecilen((s) => s.filter((x) => x[1] !== u[1]))}>Çıkar</button></td>
              </tr>
            ))}
          </tbody>
        </table>
        <h3>Mağazalar</h3>
        <div className="filtre">
          {depolar.veri?.map((d) => (
            <label key={d.no} className="kutu">
              <input type="checkbox" checked={magazalar.includes(d.no)}
                onChange={(e) => setMagazalar((m) => (e.target.checked ? [...m, d.no] : m.filter((x) => x !== d.no)))} /> {d.no} · {d.ad.trim()}
            </label>
          ))}
          <button className="ikincil" onClick={() => setMagazalar(depolar.veri?.map((d) => d.no) ?? [])}>Hepsini seç</button>
        </div>
        <MesajKutusu mesaj={mesaj} />
        <div className="kaydet">
          <button disabled={bekle || !ad.trim() || secilen.length === 0 || magazalar.length === 0} onClick={ata}>
            {bekle ? "Atanıyor…" : `Mağazalara ata (${secilen.length} ürün · ${magazalar.length} mağaza)`}
          </button>
        </div>
      </div>

      <h2>Atanan kontrollü sayımlar</h2>
      <Durum hata={atamalar.hata} yukleniyor={atamalar.yukleniyor} />
      <table>
        <thead><tr><th>Sayım</th><th>Tarih</th><th>Mağaza</th><th className="s">Sayılan</th><th>Durum</th><th>Mikro</th></tr></thead>
        <tbody>
          {atamalar.veri?.length === 0 && <tr><td colSpan={6} className="bos">Atama yok.</td></tr>}
          {atamalar.veri?.flatMap((a) => a.sayimlar.map((s, i) => (
            <tr key={s.id} className="tiklanir" onClick={() => ac(s.id)}>
              <td>{i === 0 ? <><b>{a.ad}</b><small className="not"> · {a.olusturan}, {saat(a.zaman)}</small></> : ""}</td>
              <td>{i === 0 ? tarih(a.tarih) : ""}</td>
              <td>{s.depoNo} · {depoAdi(s.depoNo)}</td>
              <td className={"s" + (s.satirSayisi < s.atananSayisi ? "" : " b")}>{s.satirSayisi} / {s.atananSayisi}</td>
              <td className={s.durum === 1 ? "b" : ""}>{DURUM[s.durum]}</td>
              <td>{[s.girisFisi, s.cikisFisi].filter(Boolean).join(", ")}</td>
            </tr>
          )))}
        </tbody>
      </table>
    </>
  );
}
