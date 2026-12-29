import { useState } from "react";
import { api, miktar, para, qs, saat, sayiOku, tarih } from "../api";
import { Cipler, Durum, Mesaj, MesajKutusu, useVeri, YazmaDurumu } from "../ortak";
import { Resim } from "./EvrakFoto";

type Ozet = {
  id: number; tur: "planli" | "plansiz" | "iade" | "satis"; depo: number; depoAdi: string; cariKod: string; cariAd: string; belgeNo: string; tarih: string;
  siparisler: string; durum: "bekliyor" | "yaziliyor" | "onaylandi" | "reddedildi"; olusturan: string; zaman: string; onaylayan: string | null;
  onayZamani: string | null; redSebebi: string | null; mikroSeri: string | null; mikroSira: number | null; satirSayisi: number; miktar: number; tutar: number;
};
type Satir = {
  satirNo: number; stokKodu: string; urunAdi: string; birim: string; miktar: number; birimFiyat: number; onayMiktar: number | null; onayFiyat: number | null;
  siparisMiktar: number | null; oncedenGelen: number | null; siparisFiyat: number | null;
};
type Gelmeyen = { seri: string; sira: number; stokKodu: string; urunAdi: string; birim: string; miktar: number; teslim: number; kalan: number };
type Detay = { talep: Ozet; satirlar: Satir[]; gelmeyenler: Gelmeyen[] };
type Foto = { yol: string };

const DURUM: Record<Ozet["durum"], string> = { bekliyor: "Onay bekliyor", yaziliyor: "Mikro'ya yazılıyor", onaylandi: "Mikro'ya işlendi", reddedildi: "Reddedildi" };
const siparisMetni = (s: string) => s.split(";").filter(Boolean).map((x) => x.replace("|", " ")).join(", ");

/** Terminalden gelen planlı / plansız toptan alış irsaliyeleri: merkez miktar ve fiyatı düzeltir, onaylar, Mikro'ya yazılır. */
export default function AlisIrsaliyeOnay({ onayYetkisi }: { onayYetkisi: boolean }) {
  const [durum, setDurum] = useState<string>("bekliyor");
  const [yenile, setYenile] = useState(0);
  const [secili, setSecili] = useState<number | null>(null);
  const liste = useVeri<Ozet[]>(`/api/alis-irsaliye-talep?${qs({ durum: durum === "hepsi" ? null : durum, y: yenile })}`);

  if (secili) return <IrsaliyeDetay id={secili} onayYetkisi={onayYetkisi} geri={() => { setSecili(null); setYenile((x) => x + 1); }} />;

  return (
    <section>
      <h1>Alış irsaliyesi onayı</h1>
      <p className="not">
        Mağazaların terminalden girdiği toptan alış irsaliyeleri burada bekler. <b>Planlı</b> irsaliye tedarikçiye verilen siparişe karşı mal kabuldür;
        sipariş, gelen ve fark yan yana görünür. <b>Plansız</b> irsaliye siparişe bağlı değildir. <b>İade</b> tedarikçiye geri gönderilen,
        <b>Toptan satış</b> müşteriye çıkan maldır. Onaya kadar Mikro'ya hiçbir şey yazılmaz.
      </p>
      <div className="filtre">
        <Cipler secenekler={[["bekliyor", "Onay bekleyen"], ["onaylandi", "Mikro'ya işlenen"], ["reddedildi", "Reddedilen"], ["hepsi", "Hepsi"]]} deger={durum} degisti={setDurum} />
      </div>
      <Durum hata={liste.hata} yukleniyor={liste.yukleniyor} />
      {liste.veri?.length === 0 && <p className="bilgi">İrsaliye yok.</p>}
      {!!liste.veri?.length && (
        <table>
          <thead><tr><th>No</th><th>Zaman</th><th>Tür</th><th>Mağaza</th><th>Cari</th><th>İrs. no</th><th className="s">Kalem</th><th className="s">Tutar</th><th>Durum</th></tr></thead>
          <tbody>
            {liste.veri.map((t) => (
              <tr key={t.id} className="tiklanir" onClick={() => setSecili(t.id)}>
                <td>{t.id}</td>
                <td>{tarih(t.zaman)} {saat(t.zaman)}<br /><small className="not">{t.olusturan}</small></td>
                <td>{t.tur === "planli" ? <><b>Planlı</b><br /><small className="not">{siparisMetni(t.siparisler)}</small></> : t.tur === "iade" ? <b className="eksi">İade</b> : t.tur === "satis" ? <b>Toptan satış</b> : "Plansız"}</td>
                <td>{t.depo} · {t.depoAdi}</td>
                <td>{t.cariAd}<br /><small className="not">{t.cariKod}</small></td>
                <td>{t.belgeNo}</td>
                <td className="s">{t.satirSayisi}</td>
                <td className="s">{para(t.tutar)}</td>
                <td className={t.durum === "bekliyor" ? "b" : ""}>{DURUM[t.durum]}
                  {t.mikroSira != null && <small className="not"><br />{t.mikroSeri} {t.mikroSira}</small>}
                  {t.redSebebi && <small className="not"><br />{t.redSebebi}</small>}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}

function IrsaliyeDetay({ id, onayYetkisi, geri }: { id: number; onayYetkisi: boolean; geri: () => void }) {
  const d = useVeri<Detay>(`/api/alis-irsaliye-talep/${id}`);
  const [duzelt, setDuzelt] = useState<Record<string, { miktar: string; fiyat: string }>>({});
  const [mesaj, setMesaj] = useState<Mesaj>(null);
  const [mesgul, setMesgul] = useState(false);
  const [fotolar, setFotolar] = useState<Foto[] | null>(null);
  const t = d.veri?.talep;
  const acik = t?.durum === "bekliyor" && onayYetkisi;
  const planli = t?.tur === "planli";
  const iade = t?.tur === "iade";
  const satis = t?.tur === "satis";

  if (!t) return <section><button className="ikincil" onClick={geri}>← İrsaliyeler</button><Durum hata={d.hata} yukleniyor={d.yukleniyor} /></section>;

  const deger = (s: Satir) => {
    const x = duzelt[s.stokKodu];
    return {
      miktar: x ? sayiOku(x.miktar) : s.onayMiktar ?? s.miktar,
      fiyat: x ? sayiOku(x.fiyat) : s.onayFiyat ?? s.birimFiyat,
    };
  };
  const satirlar = d.veri!.satirlar;
  const toplam = satirlar.reduce((a, s) => { const v = deger(s); return a + (isNaN(v.miktar) || isNaN(v.fiyat) ? 0 : v.miktar * v.fiyat); }, 0);

  function degistir(s: Satir, alan: "miktar" | "fiyat", v: string) {
    setDuzelt((o) => {
      const mevcut = o[s.stokKodu] ?? { miktar: String(s.miktar).replace(".", ","), fiyat: String(s.birimFiyat).replace(".", ",") };
      return { ...o, [s.stokKodu]: { ...mevcut, [alan]: v } };
    });
  }

  async function yazdir() {
    setMesaj(null);
    try {
      const r = await api.post<{ yazici: string; sayfa: number }>(`/api/alis-irsaliye-talep/${id}/yazdir`, {});
      setMesaj({ tur: "bilgi", metin: `İade irsaliyesi ${r.yazici} yazıcısına gönderildi (${r.sayfa} sayfa).` });
    } catch (err) {
      setMesaj({ tur: "hata", metin: (err as Error).message });
    }
  }

  async function onayla() {
    const liste = satirlar.map((s) => ({ stokKodu: s.stokKodu, miktar: deger(s).miktar, birimFiyat: deger(s).fiyat }));
    if (liste.some((x) => isNaN(x.miktar) || isNaN(x.birimFiyat) || x.miktar < 0 || x.birimFiyat < 0)) { setMesaj({ tur: "hata", metin: "Miktar ve fiyatlar geçerli olmalı." }); return; }
    if (!window.confirm(`${t!.cariAd} ${satis ? "toptan satış irsaliyesi" : iade ? "toptan alış iade irsaliyesi" : "toptan alış irsaliyesi"} (${para(toplam)} TL, KDV hariç) Mikro'ya yazılsın mı?`
      + (iade ? " Mallar depodan çıkar, tedarikçiye iade olarak yazılır; faturası Mikro'da kesilir." : "")
      + (satis ? " Mallar depodan çıkar, müşteriye satış irsaliyesi olarak yazılır; faturası Mikro'da kesilir." : "")
      + (planli ? " Satırlar siparişe bağlanır, siparişin teslim miktarı artar." : ""))) return;
    setMesgul(true);
    setMesaj(null);
    try {
      const r = await api.post<{ seri: string; sira: number; toplam: number }>(`/api/alis-irsaliye-talep/${id}/onayla`, { satirlar: liste });
      setMesaj({ tur: "bilgi", metin: `Mikro'ya yazıldı: ${satis ? "satış" : iade ? "iade" : "alış"} irsaliyesi ${r.seri} ${r.sira}, toplam ${para(r.toplam)} TL (KDV dahil).` });
      setDuzelt({});
      d.yenile();
    } catch (err) {
      setMesaj({ tur: "hata", metin: (err as Error).message });
    }
    setMesgul(false);
  }

  async function reddet() {
    const sebep = window.prompt("Reddetme sebebi (mağaza görür):", "");
    if (sebep == null) return;
    setMesgul(true);
    try {
      await api.post(`/api/alis-irsaliye-talep/${id}/reddet`, { sebep });
      d.yenile();
    } catch (err) {
      setMesaj({ tur: "hata", metin: (err as Error).message });
    }
    setMesgul(false);
  }

  async function fotoGoster() {
    try {
      const r = await api.get<{ fotograflar: Foto[] }[]>(`/api/fotograf?${qs({ tur: "alis_irsaliyesi", seri: "AIT", sira: id, bas: t!.zaman.slice(0, 10) })}`);
      setFotolar(r.flatMap((e) => e.fotograflar));
    } catch (err) {
      setMesaj({ tur: "hata", metin: (err as Error).message });
    }
  }

  return (
    <section>
      <header className="sayfa-baslik">
        <h1>{satis ? "Toptan satış irsaliyesi" : iade ? "Alış iade irsaliyesi" : "Alış irsaliyesi"} {id}{satis ? "" : ` · ${planli ? "Planlı" : iade ? "İade" : "Plansız"}`}</h1>
        <button className="ikincil" onClick={geri}>← İrsaliyeler</button>
      </header>
      {acik && <YazmaDurumu />}
      <p className="not">
        <b>{t.cariAd}</b> ({t.cariKod}) · {t.depo} · {t.depoAdi} · irsaliye no <b>{t.belgeNo || "—"}</b> · {tarih(t.tarih)} · giren {t.olusturan}, {saat(t.zaman)}
        {planli && <> · sipariş <b>{siparisMetni(t.siparisler)}</b></>}
        <br />Durum: <b>{DURUM[t.durum]}</b>{t.mikroSira != null ? ` · Mikro ${t.mikroSeri} ${t.mikroSira}` : ""}{t.redSebebi ? ` · ${t.redSebebi}` : ""}
        {" "}<button className="ikincil" onClick={fotoGoster}>📷 Fotoğraf</button>
        {iade && t.durum !== "reddedildi" && <>{" "}<button className="ikincil" onClick={yazdir}>🖨 Mağaza yazıcısına gönder</button></>}
      </p>
      {fotolar && (fotolar.length === 0 ? <p className="bilgi">Fotoğraf yok.</p>
        : <div className="foto-satir">{fotolar.map((f) => <a key={f.yol} className="foto-kucuk"><Resim yol={f.yol} /></a>)}</div>)}
      <MesajKutusu mesaj={mesaj} />
      <Durum hata={d.hata} yukleniyor={d.yukleniyor} />
      <table>
        <thead>
          <tr>
            <th>Ürün</th>
            {planli && <><th className="s">Sipariş</th><th className="s">Önceden gelen</th></>}
            <th className="s">{iade ? "İade" : satis ? "Çıkan" : "Gelen"}</th>{planli && <th className="s">Fark</th>}
            <th className="s">Birim fiyat</th>{planli && <th className="s">Sip. fiyatı</th>}<th className="s">Tutar</th>
          </tr>
        </thead>
        <tbody>
          {satirlar.map((s) => {
            const v = deger(s);
            const kalan = s.siparisMiktar != null ? s.siparisMiktar - (s.oncedenGelen ?? 0) : null;
            const fark = kalan != null && !isNaN(v.miktar) ? v.miktar - kalan : null;
            const renk = !planli ? "" : s.siparisMiktar == null ? "yeni" : fark === 0 ? "tam" : (fark ?? 0) < 0 ? "eksik" : "fazla";
            const x = duzelt[s.stokKodu];
            return (
              <tr key={s.stokKodu} className={"irs-" + renk}>
                <td>{s.urunAdi}<br /><small className="not">{s.stokKodu}{renk === "yeni" ? " · siparişte yok" : ""}</small></td>
                {planli && <><td className="s">{miktar(s.siparisMiktar)}</td><td className="s">{miktar(s.oncedenGelen)}</td></>}
                <td className="s">{acik
                  ? <input className="adet" inputMode="decimal" value={x?.miktar ?? String(s.miktar).replace(".", ",")} onChange={(e) => degistir(s, "miktar", e.target.value)} />
                  : miktar(v.miktar)} {s.birim}</td>
                {planli && <td className={"s b" + ((fark ?? 0) < 0 ? " eksi" : "")}>{fark == null ? "yeni" : fark === 0 ? "✓" : (fark > 0 ? "+" : "") + miktar(fark)}</td>}
                <td className="s">{acik
                  ? <input className="adet" inputMode="decimal" value={x?.fiyat ?? String(s.birimFiyat).replace(".", ",")} onChange={(e) => degistir(s, "fiyat", e.target.value)} />
                  : para(v.fiyat)}</td>
                {planli && <td className="s">{s.siparisFiyat != null ? para(s.siparisFiyat) : ""}</td>}
                <td className="s">{isNaN(v.miktar * v.fiyat) ? "" : para(v.miktar * v.fiyat)}</td>
              </tr>
            );
          })}
        </tbody>
      </table>
      {planli && d.veri!.gelmeyenler.length > 0 && (
        <>
          <h3>Siparişte olup gelmeyenler ({d.veri!.gelmeyenler.length})</h3>
          <table>
            <thead><tr><th>Ürün</th><th>Sipariş</th><th className="s">Sipariş</th><th className="s">Önceden gelen</th><th className="s">Açık kalan</th></tr></thead>
            <tbody>
              {d.veri!.gelmeyenler.map((g) => (
                <tr key={`${g.seri}-${g.sira}-${g.stokKodu}-${g.miktar}`}>
                  <td>{g.urunAdi}</td><td>{g.seri} {g.sira}</td><td className="s">{miktar(g.miktar)}</td><td className="s">{miktar(g.teslim)}</td><td className="s eksi">{miktar(g.kalan)} {g.birim}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <p className="not">Gelmeyen ürünler siparişte açık kalır; sonraki irsaliyeyle gelebilir.</p>
        </>
      )}
      <div className="toplamlar"><span>{satirlar.length} kalem</span><span>Ara toplam (KDV hariç): <b>{para(toplam)}</b> TL</span></div>
      {acik && (
        <>
          <p className="not">
            Onayda Mikro'ya <b>toptan alış irsaliyesi</b> yazılır (mağazanın serisiyle, evrak tipi 13).
            {planli && " Gelen miktar siparişin açık kalanına kadar siparişe bağlanır (siparişin teslim miktarı artar), fazlası ve siparişte olmayanlar bağsız satır olur."}
            {" "}Miktarı 0 yapılan satır yazılmaz.
          </p>
          <div className="kaydet">
            <button className="ikincil" disabled={mesgul} onClick={reddet}>Reddet</button>
            <button disabled={mesgul} onClick={onayla}>{mesgul ? "Yazılıyor…" : "Onayla, Mikro'ya işle"}</button>
          </div>
        </>
      )}
    </section>
  );
}
