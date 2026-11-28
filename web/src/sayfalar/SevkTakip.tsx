import { useState } from "react";
import { api, miktar, qs, saat, sayiOku } from "../api";
import { Cipler, Durum, Mesaj, MesajKutusu, useVeri, YazmaDurumu } from "../ortak";
import { Resim } from "./EvrakFoto";

type Ozet = {
  id: number; cikisDepo: number; cikisAdi: string; girisDepo: number; girisAdi: string; tarih: string;
  durum: "yolda" | "fark" | "yaziliyor" | "islendi" | "iptal"; olusturan: string; zaman: string; teslimAlan: string | null; teslimZamani: string | null;
  onaylayan: string | null; onayZamani: string | null; aciklama: string | null; mikroSeri: string | null; mikroSira: number | null;
  satirSayisi: number; gonderilen: number; gelen: number | null; farkSayisi: number;
};
type Satir = { satirNo: number; stokKodu: string; urunAdi: string; birim: string; barkod: string; miktar: number; gelenMiktar: number | null; onayMiktar: number | null };
type Detay = { sevk: Ozet; satirlar: Satir[] };
type Foto = { yol: string };

const DURUM: Record<Ozet["durum"], string> = {
  yolda: "🚚 Yolda", fark: "⚠ Farklı teslim · onay bekliyor", yaziliyor: "Mikro'ya yazılıyor", islendi: "✓ Mikro'ya işlendi", iptal: "✕ İptal",
};

/** Yoldan bu yana geçen süre (teslim alındıysa teslime kadar). */
function sure(bas: string, bit?: string | null) {
  const dk = Math.max(0, Math.round(((bit ? new Date(bit) : new Date()).getTime() - new Date(bas).getTime()) / 60000));
  if (dk < 60) return `${dk} dk`;
  if (dk < 1440) return `${Math.floor(dk / 60)} sa ${dk % 60} dk`;
  return `${Math.floor(dk / 1440)} gün ${Math.floor(dk / 60) % 24} sa`;
}

/**
 * Depolar arası sevk takibi: gönderen depo sevki yola çıkarır, alan depo terminalde malı okutup teslim alır.
 * Fark yoksa teslimde Mikro'ya yazılır; fark varsa burada merkez Mikro'ya yazılacak miktarı seçip onaylar.
 */
export default function SevkTakip({ onayYetkisi }: { onayYetkisi: boolean }) {
  const [durum, setDurum] = useState<string>("yolda,fark");
  const [yenile, setYenile] = useState(0);
  const [secili, setSecili] = useState<number | null>(null);
  const liste = useVeri<Ozet[]>(`/api/sevk/talep?${qs({ durum: durum === "hepsi" ? null : durum, y: yenile })}`);

  if (secili) return <SevkDetay id={secili} onayYetkisi={onayYetkisi} geri={() => { setSecili(null); setYenile((x) => x + 1); }} />;

  return (
    <>
      <p className="not">
        Sevk gönderilince Mikro'ya yazılmaz, <b>yolda</b> görünür. Alan depo malı terminalde okutup teslim alır: gönderildiği gibi geldiyse sevk fişi
        hemen Mikro'ya yazılır. Eksik, fazla ya da sevkte olmayan ürün geldiyse sevk <b>farklı teslim</b> olarak burada onayınızı bekler.
      </p>
      <div className="filtre">
        <Cipler secenekler={[["yolda,fark", "Yolda + onay bekleyen"], ["fark", "Farklı teslim alınan"], ["islendi", "Mikro'ya işlenen"], ["iptal", "İptal"], ["hepsi", "Hepsi"]]}
          deger={durum} degisti={setDurum} />
      </div>
      <Durum hata={liste.hata} yukleniyor={liste.yukleniyor} />
      {liste.veri?.length === 0 && <p className="bilgi">Sevk yok.</p>}
      {!!liste.veri?.length && (
        <table>
          <thead><tr><th>No</th><th>Gönderim</th><th>Çıkış → Giriş</th><th className="s">Ürün</th><th className="s">Gönderilen</th><th className="s">Gelen</th><th>Süre</th><th>Durum</th></tr></thead>
          <tbody>
            {liste.veri.map((t) => (
              <tr key={t.id} className={"tiklanir" + (t.durum === "fark" ? " irs-eksik" : "")} onClick={() => setSecili(t.id)}>
                <td>{t.id}</td>
                <td>{saat(t.zaman)}<br /><small className="not">{t.olusturan}</small></td>
                <td>{t.cikisDepo} · {t.cikisAdi} → {t.girisDepo} · {t.girisAdi}</td>
                <td className="s">{t.satirSayisi}</td>
                <td className="s">{miktar(t.gonderilen)}</td>
                <td className={"s" + (t.farkSayisi ? " b eksi" : "")}>{t.gelen == null ? "" : miktar(t.gelen)}</td>
                <td>{t.durum === "iptal" ? "" : t.durum === "yolda" ? <b>{sure(t.zaman)}</b> : sure(t.zaman, t.teslimZamani)}</td>
                <td className={t.durum === "fark" || t.durum === "yolda" ? "b" : ""}>{DURUM[t.durum]}
                  {t.durum === "fark" && <small className="not"><br />{t.farkSayisi} üründe fark</small>}
                  {t.mikroSira != null && <small className="not"><br />{t.mikroSeri} {t.mikroSira}</small>}
                  {t.aciklama && <small className="not"><br />{t.aciklama}</small>}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </>
  );
}

function SevkDetay({ id, onayYetkisi, geri }: { id: number; onayYetkisi: boolean; geri: () => void }) {
  const d = useVeri<Detay>(`/api/sevk/talep/${id}`);
  const [duzelt, setDuzelt] = useState<Record<string, string>>({});
  const [mesaj, setMesaj] = useState<Mesaj>(null);
  const [mesgul, setMesgul] = useState(false);
  const [fotolar, setFotolar] = useState<Foto[] | null>(null);
  const t = d.veri?.sevk;

  if (!t) return <section><button className="ikincil" onClick={geri}>← Sevkler</button><Durum hata={d.hata} yukleniyor={d.yukleniyor} /></section>;

  const acik = t.durum === "fark" && onayYetkisi;
  const satirlar = d.veri!.satirlar;
  const yazilacak = (s: Satir) => (duzelt[s.stokKodu] != null ? sayiOku(duzelt[s.stokKodu]) : s.onayMiktar ?? s.gelenMiktar ?? 0);

  async function onayla() {
    const liste = satirlar.map((s) => ({ stokKodu: s.stokKodu, miktar: yazilacak(s) }));
    if (liste.some((x) => isNaN(x.miktar) || x.miktar < 0)) { setMesaj({ tur: "hata", metin: "Miktarlar geçerli olmalı." }); return; }
    if (!window.confirm(`Sevk ${id} (${t!.cikisAdi} → ${t!.girisAdi}) seçtiğiniz miktarlarla Mikro'ya yazılsın mı?`)) return;
    setMesgul(true);
    setMesaj(null);
    try {
      const r = await api.post<{ seri: string; sira: number; satirSayisi: number }>(`/api/sevk/talep/${id}/onayla`, { satirlar: liste });
      setMesaj({ tur: "bilgi", metin: `Mikro'ya yazıldı: depolar arası sevk fişi ${r.seri} ${r.sira}, ${r.satirSayisi} satır.` });
      setDuzelt({});
      d.yenile();
    } catch (err) {
      setMesaj({ tur: "hata", metin: (err as Error).message });
    }
    setMesgul(false);
  }

  async function reddet() {
    const sebep = window.prompt("Reddetme sebebi (Mikro'ya hiçbir şey yazılmaz):", "");
    if (sebep == null) return;
    setMesgul(true);
    try {
      await api.post(`/api/sevk/talep/${id}/reddet`, { sebep });
      d.yenile();
    } catch (err) {
      setMesaj({ tur: "hata", metin: (err as Error).message });
    }
    setMesgul(false);
  }

  async function fotoGoster() {
    try {
      const r = await api.get<{ fotograflar: Foto[] }[]>(`/api/fotograf?${qs({ tur: "sevk", seri: "SVK", sira: id, bas: t!.zaman.slice(0, 10) })}`);
      setFotolar(r.flatMap((e) => e.fotograflar));
    } catch (err) {
      setMesaj({ tur: "hata", metin: (err as Error).message });
    }
  }

  return (
    <section>
      <header className="sayfa-baslik">
        <h2>Sevk {id} · {t.cikisDepo} {t.cikisAdi} → {t.girisDepo} {t.girisAdi}</h2>
        <button className="ikincil" onClick={geri}>← Sevkler</button>
      </header>
      {acik && <YazmaDurumu />}
      <p className="not">
        Gönderen <b>{t.olusturan}</b>, {saat(t.zaman)}
        {t.teslimZamani && <> · teslim alan <b>{t.teslimAlan}</b>, {saat(t.teslimZamani)} ({sure(t.zaman, t.teslimZamani)} yolda)</>}
        {t.durum === "yolda" && <> · <b>{sure(t.zaman)}</b> yolda</>}
        <br />Durum: <b>{DURUM[t.durum]}</b>{t.mikroSira != null ? ` · Mikro ${t.mikroSeri} ${t.mikroSira}` : ""}{t.onaylayan ? ` · ${t.onaylayan}` : ""}
        {t.aciklama ? ` · ${t.aciklama}` : ""}
        {" "}<button className="ikincil" onClick={fotoGoster}>📷 Fotoğraf</button>
      </p>
      {fotolar && (fotolar.length === 0 ? <p className="bilgi">Fotoğraf yok.</p>
        : <div className="foto-satir">{fotolar.map((f) => <a key={f.yol} className="foto-kucuk"><Resim yol={f.yol} /></a>)}</div>)}
      <MesajKutusu mesaj={mesaj} />
      <table>
        <thead>
          <tr><th>Ürün</th><th className="s">Gönderilen</th><th className="s">Gelen</th><th className="s">Fark</th><th className="s">Mikro'ya yazılacak</th></tr>
        </thead>
        <tbody>
          {satirlar.map((s) => {
            const gelen = s.gelenMiktar;
            const fark = gelen == null ? null : gelen - s.miktar;
            const renk = s.miktar === 0 ? "yeni" : fark == null ? "" : fark === 0 ? "tam" : fark < 0 ? "eksik" : "fazla";
            return (
              <tr key={s.satirNo} className={renk ? "irs-" + renk : ""}>
                <td>{s.urunAdi}<br /><small className="not">{s.stokKodu}{s.miktar === 0 ? " · sevkte yok" : ""}</small></td>
                <td className="s">{miktar(s.miktar)} {s.birim}</td>
                <td className="s">{gelen == null ? "—" : miktar(gelen)}</td>
                <td className={"s b" + ((fark ?? 0) < 0 ? " eksi" : "")}>{fark == null ? "" : fark === 0 ? "✓" : (fark > 0 ? "+" : "") + miktar(fark)}</td>
                <td className="s">{acik
                  ? <input className="adet" inputMode="decimal" value={duzelt[s.stokKodu] ?? String(s.gelenMiktar ?? 0).replace(".", ",")}
                      onChange={(e) => setDuzelt((o) => ({ ...o, [s.stokKodu]: e.target.value }))} />
                  : s.onayMiktar != null ? miktar(s.onayMiktar) : ""}</td>
              </tr>
            );
          })}
        </tbody>
      </table>
      {acik && (
        <>
          <p className="not">
            Mikro'ya yazılacak miktar varsayılan olarak <b>gelen</b> miktardır; isterseniz gönderilen miktarı yazın. Miktarı 0 olan ürün yazılmaz.
            Onayda Mikro'ya {t.cikisAdi} → {t.girisAdi} depolar arası sevk fişi bugünün tarihiyle yazılır. Eksik gelen mal çıkış deposunda kalır.
          </p>
          <div className="kaydet">
            <button className="ikincil" disabled={mesgul} onClick={() => setDuzelt(Object.fromEntries(satirlar.map((s) => [s.stokKodu, String(s.miktar).replace(".", ",")])))}>
              Gönderilen miktarları yaz
            </button>
            <button className="ikincil" disabled={mesgul} onClick={reddet}>Reddet</button>
            <button disabled={mesgul} onClick={onayla}>{mesgul ? "Yazılıyor…" : "Onayla, Mikro'ya işle"}</button>
          </div>
        </>
      )}
      {t.durum === "fark" && !onayYetkisi && <p className="bilgi">Bu sevk sevk onayı yetkisi olan merkez kullanıcısının onayını bekliyor.</p>}
    </section>
  );
}
