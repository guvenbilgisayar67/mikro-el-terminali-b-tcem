import { useEffect, useState } from "react";
import { api, para, qs, saat, sayiOku, tarih } from "../api";
import { Cipler, Durum, Mesaj, MesajKutusu, useVeri } from "../ortak";
import { Resim } from "./EvrakFoto";

type Talep = {
  id: number; depo: number; depoAdi: string; cariKod: string; cariAd: string; sekil: "nakit" | "havale"; tutar: number; aciklama: string;
  durum: "bekliyor" | "yaziliyor" | "onaylandi" | "reddedildi"; olusturan: string; zaman: string; onaylayan: string | null; onayZamani: string | null;
  redSebebi: string | null; onayTutar: number | null; hesapKod: string | null; mikroEvrakTip: number | null; mikroSira: number | null;
  bakiye: number | null; varsayilanHesap: string | null;
};
type Hesap = { kod: string; ad: string };
type Hesaplar = { kasalar: Hesap[]; bankalar: Hesap[] };
type Foto = { yol: string };
type EvrakFotolari = { fotograflar: Foto[] };

const DURUM: Record<Talep["durum"], string> = { bekliyor: "Onay bekliyor", yaziliyor: "Mikro'ya yazılıyor", onaylandi: "Onaylandı", reddedildi: "Reddedildi" };
const SEKIL: Record<Talep["sekil"], string> = { nakit: "Nakit (kasadan)", havale: "Havale" };

/** Mağazaların terminalden bildirdiği cari ödemeleri: patron tutarı ve kasayı / bankayı düzeltir, onaylar, Mikro'ya yazılır. */
export default function OdemeOnay({ onayYetkisi }: { onayYetkisi: boolean }) {
  const [durum, setDurum] = useState<string>("bekliyor");
  const [yenile, setYenile] = useState(0);
  const liste = useVeri<Talep[]>(`/api/odeme-talep?${qs({ durum: durum === "hepsi" ? null : durum, y: yenile })}`);
  const hesaplar = useVeri<Hesaplar>(onayYetkisi ? "/api/odeme-talep/hesaplar" : null);

  return (
    <section>
      <h1>Ödeme onayı</h1>
      <p className="not">
        Mağazaların terminalden bildirdiği cari ödemeleri burada onay bekler. Tutarı, ödeme şeklini ve kasayı / bankayı değiştirebilirsiniz.
        <b> Onayla</b> denince Mikro'ya yazılır: nakit ödeme <b>kasa ödeme fişi</b> (cari borçlanır, kasadan çıkış), havale <b>tediye makbuzu</b> (havale emriyle).
        Onaya kadar Mikro'ya hiçbir şey yazılmaz. Bakiye: Mikro'daki cari bakiye (eksi: cariye borçluyuz).
      </p>
      <div className="filtre">
        <Cipler secenekler={[["bekliyor", "Onay bekleyen"], ["onaylandi", "Onaylanan"], ["reddedildi", "Reddedilen"], ["hepsi", "Hepsi"]]} deger={durum} degisti={setDurum} />
      </div>
      <Durum hata={liste.hata} yukleniyor={liste.yukleniyor} />
      {liste.veri?.length === 0 && <p className="bilgi">Ödeme yok.</p>}
      {!!liste.veri?.length && (
        <div className="blok">
          <table>
            <thead>
              <tr><th>Zaman</th><th>Mağaza</th><th>Cari</th><th className="s">Bakiye</th><th>Şekil / kasa</th><th className="s">Tutar</th><th>Durum</th><th></th></tr>
            </thead>
            <tbody>
              {liste.veri.map((t) => <Satir key={t.id} t={t} hesaplar={hesaplar.veri} onayYetkisi={onayYetkisi} bitti={() => setYenile((x) => x + 1)} />)}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}

function Satir({ t, hesaplar, onayYetkisi, bitti }: { t: Talep; hesaplar: Hesaplar | null; onayYetkisi: boolean; bitti: () => void }) {
  const acik = t.durum === "bekliyor" && onayYetkisi;
  const [sekil, setSekil] = useState(t.sekil);
  const [hesap, setHesap] = useState(t.varsayilanHesap ?? "");
  const [tutar, setTutar] = useState(String(t.tutar).replace(".", ","));
  const [mesaj, setMesaj] = useState<Mesaj>(null);
  const [mesgul, setMesgul] = useState(false);
  const [fotolar, setFotolar] = useState<Foto[] | null>(null);

  useEffect(() => { if (sekil !== t.sekil || !t.varsayilanHesap) setHesap(sekil === t.sekil ? t.varsayilanHesap ?? "" : ""); }, [sekil, t.sekil, t.varsayilanHesap]);

  const secenekler = (sekil === "nakit" ? hesaplar?.kasalar : hesaplar?.bankalar) ?? [];

  async function onayla() {
    const tl = sayiOku(tutar);
    if (!tl || tl <= 0) { setMesaj({ tur: "hata", metin: "Geçerli bir tutar yazın." }); return; }
    if (!hesap) { setMesaj({ tur: "hata", metin: sekil === "nakit" ? "Kasa seçin." : "Banka seçin." }); return; }
    if (!window.confirm(`${t.cariAd} carisine ${para(tl)} ${sekil === "nakit" ? "kasa ödeme fişi" : "tediye makbuzu (havale)"} Mikro'ya yazılsın mı?`)) return;
    setMesgul(true);
    setMesaj(null);
    try {
      const r = await api.post<{ evrakTip: number; sira: number }>(`/api/odeme-talep/${t.id}/onayla`, { tutar: tl, sekil, hesapKod: hesap });
      setMesaj({ tur: "bilgi", metin: `Mikro'ya yazıldı (evrak sıra ${r.sira}).` });
      bitti();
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
      await api.post(`/api/odeme-talep/${t.id}/reddet`, { sebep });
      bitti();
    } catch (err) {
      setMesaj({ tur: "hata", metin: (err as Error).message });
    }
    setMesgul(false);
  }

  async function fotoGoster() {
    try {
      const r = await api.get<EvrakFotolari[]>(`/api/fotograf?${qs({ tur: "odeme", seri: "ODM", sira: t.id, bas: t.zaman.slice(0, 10) })}`);
      setFotolar(r.flatMap((e) => e.fotograflar));
    } catch (err) {
      setMesaj({ tur: "hata", metin: (err as Error).message });
    }
  }

  return (
    <>
      <tr>
        <td>{tarih(t.zaman)} {saat(t.zaman)}<br /><small className="not">{t.olusturan}</small></td>
        <td>{t.depo} · {t.depoAdi}</td>
        <td><b>{t.cariAd}</b><br /><small className="not">{t.cariKod}{t.aciklama ? ` · ${t.aciklama}` : ""}</small>
          <br /><button className="ikincil" onClick={fotoGoster}>📷 Fotoğraf</button></td>
        <td className={"s" + (t.bakiye != null && t.bakiye < 0 ? " eksi" : "")}>{t.bakiye != null ? para(t.bakiye) : ""}</td>
        <td>
          {acik ? (
            <>
              <select value={sekil} onChange={(e) => setSekil(e.target.value as Talep["sekil"])}>
                <option value="nakit">Nakit (kasadan)</option><option value="havale">Havale</option>
              </select>
              <br />
              <select value={hesap} onChange={(e) => setHesap(e.target.value)}>
                <option value="">{sekil === "nakit" ? "Kasa seçin" : "Banka seçin"}</option>
                {secenekler.map((h) => <option key={h.kod} value={h.kod}>{h.kod} · {h.ad}</option>)}
              </select>
            </>
          ) : <>{SEKIL[t.sekil]}{t.hesapKod ? <><br /><small className="not">{t.hesapKod}</small></> : null}</>}
        </td>
        <td className="s">{acik ? <input className="adet" inputMode="decimal" value={tutar} onChange={(e) => setTutar(e.target.value)} /> : para(t.onayTutar ?? t.tutar)}</td>
        <td>{DURUM[t.durum]}
          {t.mikroSira != null && <small className="not"><br />Mikro sıra {t.mikroSira}</small>}
          {t.redSebebi && <small className="not"><br />{t.redSebebi}</small>}
          {t.onaylayan && <small className="not"><br />{t.onaylayan} · {tarih(t.onayZamani)}</small>}</td>
        <td>{acik && (
          <>
            <button disabled={mesgul} onClick={onayla}>Onayla → Mikro</button>{" "}
            <button className="ikincil" disabled={mesgul} onClick={reddet}>Reddet</button>
          </>
        )}</td>
      </tr>
      {(mesaj || fotolar) && (
        <tr>
          <td colSpan={8}>
            <MesajKutusu mesaj={mesaj} />
            {fotolar && (fotolar.length === 0 ? <p className="bilgi">Fotoğraf yok.</p>
              : <div className="foto-satir">{fotolar.map((f) => <a key={f.yol} className="foto-kucuk"><Resim yol={f.yol} /></a>)}</div>)}
          </td>
        </tr>
      )}
    </>
  );
}
