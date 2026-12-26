import { useState } from "react";
import { bugun, csvIndir, gunEkle, para, qs, tarih } from "../api";
import { Cipler, Durum, oranSinifi, useVeri, yuzde } from "../ortak";

type Satir = {
  sira: number; tarih: string; zaman: string; stokKodu: string; barkod: string; urunAdi: string; eskiFiyat: number; yeniFiyat: number;
  kdvOrani: number; sonAlisKdvDahil: number | null; karOrani: number | null; degisimYuzde: number | null;
};
type SiraAlan = "zaman" | "barkod" | "urunAdi" | "eskiFiyat" | "yeniFiyat" | "sonAlisKdvDahil" | "karOrani" | "degisimYuzde";
type Donem = "bugun" | "7" | "30";

/** Mikro'daki fiyat değişiklik fişlerinden, tarih aralığında fiyatı değişen ürünler. */
export default function FiyatDegisenler() {
  const [f, setF] = useState({ bas: gunEkle(bugun(), -6), bit: bugun(), ara: "" });
  const [ara, setAra] = useState("");
  const [donem, setDonem] = useState<Donem | null>("7");
  const [sira, setSira] = useState<{ alan: SiraAlan; azalan: boolean }>({ alan: "zaman", azalan: true });
  const { veri, hata, yukleniyor } = useVeri<Satir[]>(`/api/fiyat/degisenler?${qs(f)}`);

  const satirlar = (veri ?? []).map((s, no) => ({ ...s, no })).sort((a, b) => {
    const x = a[sira.alan], y = b[sira.alan];
    // Boş değerler (ör. alışı olmayan) her iki yönde de sona gider.
    if (x == null || y == null) return x == null && y == null ? 0 : x == null ? 1 : -1;
    const k = typeof x === "string" ? x.localeCompare(String(y), "tr") : (x as number) - (y as number);
    return sira.azalan ? -k : k;
  });
  const artan = satirlar.filter((s) => s.yeniFiyat > s.eskiFiyat).length;
  const inen = satirlar.filter((s) => s.yeniFiyat < s.eskiFiyat).length;
  const Baslik = ({ alan, ad, sag = true }: { alan: SiraAlan; ad: string; sag?: boolean }) => (
    <th className={(sag ? "s " : "") + "siralanir"} title="Sıralamak için tıklayın"
      onClick={() => setSira((s) => (s.alan === alan ? { alan, azalan: !s.azalan } : { alan, azalan: alan !== "urunAdi" && alan !== "barkod" }))}>
      {ad}{sira.alan === alan ? (sira.azalan ? " ▼" : " ▲") : ""}
    </th>
  );
  const donemSec = (d: Donem) => { setDonem(d); setF({ ...f, bas: d === "bugun" ? bugun() : gunEkle(bugun(), d === "7" ? -6 : -29), bit: bugun() }); };

  return (
    <section>
      <header className="sayfa-baslik">
        <h1>Fiyatı değişenler</h1>
        <form className="filtre" onSubmit={(e) => { e.preventDefault(); setF({ ...f, ara }); }}>
          <Cipler<Donem> secenekler={[["bugun", "Bugün"], ["7", "Son 7 gün"], ["30", "Son 30 gün"]]} deger={donem} degisti={donemSec} />
          <input type="date" aria-label="Başlangıç" value={f.bas} max={f.bit} onChange={(e) => { setDonem(null); setF({ ...f, bas: e.target.value }); }} />
          <input type="date" aria-label="Bitiş" value={f.bit} max={bugun()} onChange={(e) => { setDonem(null); setF({ ...f, bit: e.target.value }); }} />
          <input placeholder="Barkod ya da ürün adı" value={ara} onChange={(e) => setAra(e.target.value)} />
          <button type="submit">Getir</button>
          {!!veri?.length && (
            <button type="button" className="ikincil" onClick={() => csvIndir(`fiyati_degisenler_${f.bas}_${f.bit}.csv`,
              ["Tarih", "Fiş no", "Barkod", "Ürün", "Eski fiyat", "Yeni fiyat", "Değişim %", "Son alış (KDV dahil)", "Kâr oranı %"],
              satirlar.map((s) => [tarih(s.tarih), s.sira, s.barkod, s.urunAdi, s.eskiFiyat, s.yeniFiyat, s.degisimYuzde, s.sonAlisKdvDahil, s.karOrani]))}>
              Excel'e aktar
            </button>
          )}
        </form>
      </header>
      <Durum hata={hata} yukleniyor={yukleniyor} />
      {veri && veri.length === 0 && <p className="bilgi">Bu aralıkta fiyatı değişen ürün yok.</p>}
      {!!veri?.length && (
        <>
          <p className="not">{satirlar.length} değişiklik · {artan} zam, {inen} indirim{satirlar.length - artan - inen ? `, ${satirlar.length - artan - inen} aynı fiyatla yeniden girilmiş` : ""}{veri.length >= 5000 ? " · ilk 5000 gösteriliyor, aralığı daraltın" : ""}</p>
          <table>
            <thead>
              <tr>
                <Baslik alan="zaman" ad="Tarih" sag={false} /><Baslik alan="barkod" ad="Barkod" sag={false} /><Baslik alan="urunAdi" ad="Ürün" sag={false} />
                <Baslik alan="eskiFiyat" ad="Eski fiyat" /><Baslik alan="yeniFiyat" ad="Yeni fiyat" /><Baslik alan="degisimYuzde" ad="Değişim" />
                <Baslik alan="sonAlisKdvDahil" ad="Son alış (KDV dahil)" /><Baslik alan="karOrani" ad="Kâr oranı" />
              </tr>
            </thead>
            <tbody>
              {satirlar.map((s) => (
                <tr key={s.no}>
                  <td>{tarih(s.tarih)}<br /><small className="not">fiş {s.sira} · {s.zaman.slice(11, 16)}</small></td>
                  <td>{s.barkod}</td>
                  <td className="b">{s.urunAdi}</td>
                  <td className="s">{para(s.eskiFiyat)}</td>
                  <td className="s b">{para(s.yeniFiyat)}</td>
                  <td className={"s b" + (s.degisimYuzde != null && s.degisimYuzde < 0 ? " eksi" : "")}>
                    {s.degisimYuzde == null ? "yeni" : `${s.degisimYuzde > 0 ? "+" : ""}${yuzde(s.degisimYuzde)}`}</td>
                  <td className="s">{s.sonAlisKdvDahil == null ? <span className="soluk">alış yok</span> : para(s.sonAlisKdvDahil)}</td>
                  <td className="s">{s.karOrani != null && <span className={"pill " + (oranSinifi(s.karOrani) === "dusuk" ? "kirmizi" : oranSinifi(s.karOrani) === "orta" ? "turuncu" : "yesil")}>{yuzde(s.karOrani)}</span>}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <p className="not">Fiyatlar KDV dahil satış fiyatı (1. fiyat listesi). Son alış: değişiklik günündeki son alış fiyatı, iskontolar düşülmüş, KDV eklenmiş.
            Kâr oranı Fiyat değişikliği ekranındaki gibi: yeni fiyatın KDV hariç hâli ile son alış farkının son alışa oranı.</p>
        </>
      )}
    </section>
  );
}
