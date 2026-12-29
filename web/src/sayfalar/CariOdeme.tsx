import { useEffect, useState } from "react";
import { api, bugun, csvIndir, isoGun, para, paraTam, qs, sayiOku, tarih } from "../api";
import { Alan, CariOzet, CariSec, Durum, Kart, Mesaj, MesajKutusu, useVeri, YazmaDurumu } from "../ortak";

type Sekil = "nakit" | "havale" | "kart" | "cek";
type Tekrar = "yok" | "hafta" | "2hafta" | "ay";
type Odeme = {
  id: number; tarih: string; cariKod: string | null; cariAd: string; sekil: Sekil; tutar: number; hesapKod: string | null;
  cekVade: string | null; cekNo: string | null; aciklama: string; durum: "plan" | "yaziliyor" | "odendi";
  mikroEvrakTip: number | null; mikroSira: number | null; olusturan: string; odeyen: string | null; odemeZamani: string | null;
  seriId: number | null; tekrar: Tekrar | null;
};
type Hesap = { kod: string; ad: string };
type Bakiye = { cariKod: string; cariAd: string; tarih: string; tutar: number; oneri: number };
type Form = { id: number | null; tarih: string; cari: CariOzet | null; serbest: boolean; cariAd: string; sekil: Sekil; tutar: string;
  hesapKod: string; cekVade: string; cekNo: string; aciklama: string; bakiye: Bakiye | null; durum: Odeme["durum"] | null;
  tekrar: Tekrar; tekrarBitis: string; seriId: number | null };

const SEKIL: Record<Sekil, string> = { havale: "Havale / EFT", nakit: "Nakit", cek: "Çek", kart: "Kredi kartı" };
const GUNLER = ["Pzt", "Sal", "Çar", "Per", "Cum", "Cmt", "Paz"];
const AYLAR = ["Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık"];
const bos = (t: string): Form => ({ id: null, tarih: t, cari: null, serbest: false, cariAd: "", sekil: "havale", tutar: "", hesapKod: "", cekVade: t,
  cekNo: "", aciklama: "", bakiye: null, durum: null, tekrar: "yok", tekrarBitis: yilSonra(t), seriId: null });
function yilSonra(t: string) { const d = new Date(t); d.setFullYear(d.getFullYear() + 1); d.setDate(d.getDate() - 1); return d.toISOString().slice(0, 10); }
function tekrarAdi(t: Tekrar | null, tarihS: string) {
  const d = new Date(tarihS), gun = d.toLocaleDateString("tr-TR", { weekday: "long" });
  return t === "hafta" ? `Her ${gun}` : t === "2hafta" ? `İki haftada bir ${gun}` : t === "ay" ? `Her ayın ${d.getDate()}. günü` : "";
}
function tekrarSayisi(f: Form) {
  if (f.tekrar === "yok" || !f.tekrarBitis || f.tekrarBitis < f.tarih) return 1;
  const b = new Date(f.tarih), s = new Date(f.tekrarBitis);
  if (f.tekrar === "ay") { let n = 0; for (let i = 0; ; i++) { const m = new Date(b.getFullYear(), b.getMonth() + i, 1);
    const g = new Date(m.getFullYear(), m.getMonth(), Math.min(b.getDate(), new Date(m.getFullYear(), m.getMonth() + 1, 0).getDate())); if (g > s) return n; n++; } }
  return Math.floor((s.getTime() - b.getTime()) / 86400000 / (f.tekrar === "hafta" ? 7 : 14)) + 1;
}
const tl = (n: number) => n.toLocaleString("tr-TR", { minimumFractionDigits: 2, maximumFractionDigits: 2 });

/** Gün / hafta kutusunun altındaki toplam ve ödeme tiplerine göre dağılımı. */
function Ozet({ liste, baslik }: { liste: Odeme[]; baslik?: string }) {
  if (liste.length === 0) return baslik ? <span className="not">{baslik}<br />—</span> : null;
  const t = (s?: Sekil) => liste.filter((o) => !s || o.sekil === s).reduce((a, o) => a + o.tutar, 0);
  return (
    <div className="gun-ozet">
      <div className="gun-toplam"><span>{baslik ?? "Toplam"}</span><b>{paraTam(t())}</b></div>
      {(["havale", "nakit", "cek", "kart"] as Sekil[]).filter((s) => t(s)).map((s) => (
        <div key={s} className={"gun-tip s-" + s}><span>{KISA[s]}</span><span>{paraTam(t(s))}</span></div>
      ))}
    </div>
  );
}
const KISA: Record<Sekil, string> = { havale: "Havale", nakit: "Nakit", cek: "Çek", kart: "K. kartı" };

/** Ayın takvimi: günlere planlanan cari ödemeleri; ödenince Mikro'ya işlenir. */
export default function CariOdeme() {
  const simdi = new Date();
  const [ay, setAy] = useState({ y: simdi.getFullYear(), m: simdi.getMonth() });
  const [yenile, setYenile] = useState(0);
  const [form, setForm] = useState<Form | null>(null);
  const [mesaj, setMesaj] = useState<Mesaj>(null);
  const [mesgul, setMesgul] = useState(false);

  // Takvim: ayın 1'inin haftasının pazartesisinden son gününün haftasının pazarına.
  const ilk = new Date(ay.y, ay.m, 1), son = new Date(ay.y, ay.m + 1, 0);
  const bas = new Date(ilk); bas.setDate(1 - ((ilk.getDay() + 6) % 7));
  const bit = new Date(son); bit.setDate(son.getDate() + (6 - ((son.getDay() + 6) % 7)));
  const gunler: string[] = [];
  for (const d = new Date(bas); d <= bit; d.setDate(d.getDate() + 1)) gunler.push(isoGun(d));
  const liste = useVeri<Odeme[]>(`/api/cari-odeme?${qs({ bas: isoGun(bas), bit: isoGun(bit), y: yenile })}`);
  const hesaplar = useVeri<{ kasalar: Hesap[]; bankalar: Hesap[]; kartlar: Hesap[]; kartHatasi: string | null }>("/api/cari-odeme/hesaplar");
  const gunun = (g: string) => (liste.veri ?? []).filter((o) => o.tarih.slice(0, 10) === g);
  const [secim, setSecim] = useState<string[]>([]);
  const ayinkiler = (liste.veri ?? []).filter((o) => new Date(o.tarih).getMonth() === ay.m);
  // Üstteki toplamlar: gün seçiliyse seçili günler, değilse ayın tamamı.
  const kapsam = secim.length ? (liste.veri ?? []).filter((o) => secim.includes(o.tarih.slice(0, 10))) : ayinkiler;
  const top = (f: (o: Odeme) => boolean) => kapsam.filter(f).reduce((t, o) => t + o.tutar, 0);
  const secDegis = (gs: string[]) => setSecim((s) => (gs.every((g) => s.includes(g)) ? s.filter((x) => !gs.includes(x)) : [...new Set([...s, ...gs])]));
  const haftalar: string[][] = [];
  for (let i = 0; i < gunler.length; i += 7) haftalar.push(gunler.slice(i, i + 7));
  const ayDegis = (n: number) => { const d = new Date(ay.y, ay.m + n, 1); setAy({ y: d.getFullYear(), m: d.getMonth() }); setForm(null); setSecim([]); };

  // Mikro carisi seçilince ya da tarih değişince: bir önceki ay sonu bakiyesi; tutar boşsa öneri yazılır.
  const cariKod = form?.cari?.kod, formTarih = form?.tarih;
  useEffect(() => {
    if (!cariKod || !formTarih) return;
    let iptal = false;
    api.get<Bakiye>(`/api/cari-odeme/bakiye?${qs({ cari: cariKod, tarih: formTarih })}`).then((b) => {
      if (iptal) return;
      setForm((f) => f && { ...f, bakiye: b, tutar: f.tutar || (b.oneri ? String(b.oneri).replace(".", ",") : "") });
    }).catch(() => {});
    return () => { iptal = true; };
  }, [cariKod, formTarih]);

  function ac(o: Odeme) {
    setMesaj(null);
    setForm({ id: o.id, tarih: o.tarih.slice(0, 10), cari: o.cariKod ? { kod: o.cariKod, unvan: o.cariAd } : null, serbest: !o.cariKod,
      cariAd: o.cariAd, sekil: o.sekil, tutar: String(o.tutar).replace(".", ","), hesapKod: o.hesapKod ?? "",
      cekVade: o.cekVade?.slice(0, 10) ?? o.tarih.slice(0, 10), cekNo: o.cekNo ?? "", aciklama: o.aciklama, bakiye: null, durum: o.durum,
      tekrar: o.tekrar ?? "yok", tekrarBitis: "", seriId: o.seriId });
  }
  const govde = (f: Form) => ({ tarih: f.tarih, cariKod: f.serbest ? null : f.cari?.kod ?? null, cariAd: f.serbest ? f.cariAd : f.cari?.unvan,
    sekil: f.sekil, tutar: sayiOku(f.tutar), hesapKod: f.hesapKod || null, cekVade: f.sekil === "cek" ? f.cekVade : null,
    cekNo: f.cekNo || null, aciklama: f.aciklama || null,
    tekrar: f.id || f.tekrar === "yok" ? null : f.tekrar, tekrarBitis: f.id || f.tekrar === "yok" ? null : f.tekrarBitis });

  async function kaydet(sonra?: (id: number) => Promise<void>) {
    if (!form) return;
    setMesgul(true); setMesaj(null);
    try {
      const o = form.id ? await api.put<Odeme>(`/api/cari-odeme/${form.id}`, govde(form)) : await api.post<Odeme>("/api/cari-odeme", govde(form));
      if (sonra) await sonra(o.id);
      else {
        const n = form.id ? 1 : tekrarSayisi(form);
        setMesaj({ tur: "bilgi", metin: n > 1 ? `${o.cariAd}: ${para(o.tutar)} TL, ${tekrarAdi(form.tekrar, form.tarih).toLowerCase()} için ${n} ödeme olarak listeye kaydedildi (${tarih(o.tarih)} – ${tarih(form.tekrarBitis)}).`
          : `${o.cariAd}: ${para(o.tutar)} TL, ${tarih(o.tarih)} listesine kaydedildi.` });
        setForm(null);
      }
      setYenile((x) => x + 1);
    } catch (e) { setMesaj({ tur: "hata", metin: (e as Error).message }); }
    setMesgul(false);
  }
  async function ode() {
    if (!form) return;
    const mikroya = !form.serbest && form.sekil !== "kart";
    const ad = form.serbest ? form.cariAd : form.cari?.unvan;
    if (!window.confirm(mikroya
      ? `${ad} için ${form.tutar} TL ${SEKIL[form.sekil].toLowerCase()} ödemesi bugünün tarihiyle Mikro'ya işlensin mi?`
      : `${ad} ${form.tutar} TL ödendi olarak işaretlensin mi? (${form.serbest ? "Mikro'da kayıtlı değil" : "kredi kartı"}: Mikro'ya yazılmaz)`)) return;
    await kaydet(async (id) => {
      const o = await api.post<Odeme>(`/api/cari-odeme/${id}/ode`, { hesapKod: form.hesapKod || null, cekVade: form.sekil === "cek" ? form.cekVade : null, cekNo: form.cekNo || null });
      setMesaj({ tur: "bilgi", metin: o.mikroSira != null ? `${o.cariAd}: ${para(o.tutar)} TL Mikro'ya işlendi (evrak ${o.mikroSira}).` : `${o.cariAd}: ödendi olarak işaretlendi.` });
      setForm(null);
    });
  }
  async function sil(sonrakiler = false) {
    if (!form?.id || !window.confirm(sonrakiler ? "Bu ödeme ve tekrarın bundan sonraki ödenmemiş ödemeleri silinsin mi?" : "Bu ödeme listeden silinsin mi?")) return;
    setMesgul(true);
    try {
      const r = await api.del<{ silinen: number }>(`/api/cari-odeme/${form.id}${sonrakiler ? "?sonrakiler=true" : ""}`);
      if (sonrakiler) setMesaj({ tur: "bilgi", metin: `${r?.silinen ?? 0} ödeme silindi.` });
      setForm(null); setYenile((x) => x + 1);
    } catch (e) { setMesaj({ tur: "hata", metin: (e as Error).message }); }
    setMesgul(false);
  }

  const kilitli = form?.durum != null && form.durum !== "plan";
  const hesapListesi = form?.sekil === "nakit" ? hesaplar.veri?.kasalar : form?.sekil === "kart" ? hesaplar.veri?.kartlar : hesaplar.veri?.bankalar;

  return (
    <section className="odeme-takvim">
      <header className="sayfa-baslik">
        <h1>Cari ödeme listesi</h1>
        <div className="filtre">
          <button className="ikincil" onClick={() => ayDegis(-1)}>‹</button>
          <b className="ay-adi">{AYLAR[ay.m]} {ay.y}</b>
          <button className="ikincil" onClick={() => ayDegis(1)}>›</button>
          <button className="ikincil" onClick={() => { setAy({ y: simdi.getFullYear(), m: simdi.getMonth() }); setForm(null); }}>Bugün</button>
          {ayinkiler.length > 0 && (
            <button className="ikincil" onClick={() => csvIndir(`cari_odeme_${ay.y}_${ay.m + 1}.csv`, ["Tarih", "Cari kodu", "Cari", "Tip", "Tutar", "Durum", "Açıklama"],
              ayinkiler.map((o) => [tarih(o.tarih), o.cariKod, o.cariAd, SEKIL[o.sekil], o.tutar, o.durum === "odendi" ? "Ödendi" : "Bekliyor", o.aciklama]))}>Excel'e aktar</button>
          )}
          <button onClick={() => { setMesaj(null); setForm(bos(bugun())); }}>+ Ödeme ekle</button>
        </div>
      </header>
      <YazmaDurumu />
      <MesajKutusu mesaj={mesaj} />
      <Durum hata={liste.hata} yukleniyor={liste.yukleniyor && !liste.veri} />
      <div className="secim-bilgi">
        {secim.length
          ? <><b>Seçili {secim.length} gün</b> ({secim.slice().sort().map((g) => +g.slice(8)).join(", ")}) <button className="ikincil" onClick={() => setSecim([])}>Seçimi temizle</button></>
          : <span className="not">Toplamlar ayın tamamı için. Günün numarasına ya da hafta toplamına tıklayarak gün seçin; üstte yalnız seçilenlerin toplamı görünür.</span>}
      </div>
      <div className="kartlar bes">
        <Kart baslik={secim.length ? "Seçili günler toplamı" : "Bu ay toplam"} deger={`${paraTam(top(() => true))} ₺`}
          alt={`${kapsam.length} ödeme · ödenen ${paraTam(top((o) => o.durum === "odendi"))} · bekleyen ${paraTam(top((o) => o.durum !== "odendi"))}`} />
        {(["havale", "nakit", "cek", "kart"] as Sekil[]).map((s) => (
          <Kart key={s} baslik={SEKIL[s]} deger={`${paraTam(top((o) => o.sekil === s))} ₺`} alt={`${kapsam.filter((o) => o.sekil === s).length} ödeme`} />
        ))}
      </div>
      <div className="takvim-duzen">
        <div className="takvim">
          {GUNLER.map((g) => <div key={g} className="takvim-gb">{g}</div>)}
          <div className="takvim-gb">Hafta</div>
          {haftalar.map((h) => [...h.map((g) => {
            const ici = gunun(g);
            const disarida = new Date(g).getMonth() !== ay.m;
            return (
              <div key={g} className={"takvim-gun" + (disarida ? " disarida" : "") + (g === bugun() ? " bugun" : "") + (form?.tarih === g && !form.id ? " secili" : "") + (secim.includes(g) ? " isaretli" : "")}>
                <button className="takvim-no" title="Günü seç / bırak" onClick={() => secDegis([g])}><b>{+g.slice(8)}</b>{secim.includes(g) && <span>✓ seçili</span>}</button>
                {ici.map((o) => (
                  <button key={o.id} className={`takvim-odeme s-${o.sekil}${o.cariKod ? "" : " serbest"}${form?.id === o.id ? " secili" : ""}`} onClick={() => ac(o)}
                    title={`${o.cariAd} · ${SEKIL[o.sekil]} · ${para(o.tutar)} TL${o.durum === "odendi" ? " · ödendi" : ""}`}>
                    <span>{o.seriId ? "↻ " : ""}{o.cariAd}</span><i>{paraTam(o.tutar)}{o.durum === "odendi" ? " ✓" : ""}</i>
                  </button>
                ))}
                <button className="takvim-ekle" onClick={() => { setMesaj(null); setForm(bos(g)); }}>+ ekle</button>
                <Ozet liste={ici} />
              </div>
            );
          }),
          <button key={"h" + h[0]} className={"takvim-hafta" + (h.some((g) => secim.includes(g)) && h.filter((g) => new Date(g).getMonth() === ay.m).every((g) => secim.includes(g)) ? " isaretli" : "")} title="Haftanın günlerini seç / bırak" onClick={() => secDegis(h.filter((g) => new Date(g).getMonth() === ay.m))}>
            <Ozet liste={h.flatMap(gunun)} baslik="Hafta" />
          </button>])}
        </div>
        {form && (
          <aside className="odeme-panel">
            <h3>{form.id ? "Ödeme" : "Yeni ödeme"} · {new Date(form.tarih).toLocaleDateString("tr-TR", { day: "numeric", month: "long", weekday: "long" })}</h3>
            {kilitli && <p className="bilgi">Ödendi{form.durum === "odendi" ? "" : " (işleniyor)"}; değiştirilemez.</p>}
            <Alan etiket="Ödeme günü"><input type="date" value={form.tarih} disabled={kilitli} onChange={(e) => setForm({ ...form, tarih: e.target.value })} /></Alan>
            <label className="kutu"><input type="checkbox" checked={form.serbest} disabled={kilitli}
              onChange={(e) => setForm({ ...form, serbest: e.target.checked, cari: null, bakiye: null })} /> Mikro'da kayıtlı değil (serbest yaz, Mikro'ya yazılmaz)</label>
            {form.serbest
              ? <Alan etiket="Ödenecek kişi / kalem"><input value={form.cariAd} disabled={kilitli} placeholder="ör. Kira, muhasebeci" onChange={(e) => setForm({ ...form, cariAd: e.target.value })} /></Alan>
              : kilitli ? <Alan etiket="Cari"><span className="secilen"><b>{form.cari?.kod}</b> {form.cari?.unvan}</span></Alan>
              : <CariSec deger={form.cari} etiket="Cari (Mikro)" degisti={(c) => setForm({ ...form, cari: c, bakiye: null, tutar: "" })} />}
            {form.bakiye && (
              <p className="not">{tarih(form.bakiye.tarih)} sonu bakiyesi: <b>{tl(Math.abs(form.bakiye.tutar))} TL {form.bakiye.tutar < 0 ? "(A) firmaya borcumuz" : form.bakiye.tutar > 0 ? "(B) firmanın bize borcu" : ""}</b>
                {form.bakiye.oneri > 0 && !kilitli && <> · <button type="button" className="baglanti" onClick={() => setForm({ ...form, tutar: String(form.bakiye!.oneri).replace(".", ",") })}>tutara yaz</button></>}</p>
            )}
            <Alan etiket="Tutar (TL)"><input inputMode="decimal" value={form.tutar} disabled={kilitli} onChange={(e) => setForm({ ...form, tutar: e.target.value })} /></Alan>
            <Alan etiket="Ödeme tipi">
              <select value={form.sekil} disabled={kilitli} onChange={(e) => setForm({ ...form, sekil: e.target.value as Sekil, hesapKod: "" })}>
                {(Object.keys(SEKIL) as Sekil[]).map((s) => <option key={s} value={s}>{SEKIL[s]}</option>)}
              </select>
            </Alan>
            {!form.serbest && (
              <Alan etiket={form.sekil === "nakit" ? "Kasa" : form.sekil === "cek" ? "Çekin banka hesabı" : form.sekil === "kart" ? "Kredi kartı" : "Banka"}>
                <select value={form.hesapKod} disabled={kilitli} onChange={(e) => setForm({ ...form, hesapKod: e.target.value })}>
                  <option value="">{form.sekil === "kart" && hesaplar.veri && !hesaplar.veri.kartlar.length ? "Mikro'da tanımlı kart yok" : "Öderken seçilecek"}</option>
                  {hesapListesi?.map((h) => <option key={h.kod} value={h.kod}>{h.kod} · {h.ad}</option>)}
                </select>
                {form.sekil === "kart" && hesaplar.veri?.kartHatasi && <small className="eksi">Kartlar Mikro'dan okunamadı: {hesaplar.veri.kartHatasi}</small>}
                {hesaplar.hata && <small className="eksi">Kasa / banka / kart listesi alınamadı: {hesaplar.hata}</small>}
              </Alan>
            )}
            {form.sekil === "cek" && !form.serbest && (
              <div className="iki">
                <Alan etiket="Çek vadesi"><input type="date" value={form.cekVade} disabled={kilitli} min={bugun()} onChange={(e) => setForm({ ...form, cekVade: e.target.value })} /></Alan>
                <Alan etiket="Çek no"><input value={form.cekNo} disabled={kilitli} onChange={(e) => setForm({ ...form, cekNo: e.target.value })} /></Alan>
              </div>
            )}
            {!form.id ? (
              <div className="iki">
                <Alan etiket="Tekrar">
                  <select value={form.tekrar} onChange={(e) => setForm({ ...form, tekrar: e.target.value as Tekrar })}>
                    <option value="yok">Tek sefer</option>
                    <option value="hafta">{tekrarAdi("hafta", form.tarih)}</option>
                    <option value="2hafta">{tekrarAdi("2hafta", form.tarih)}</option>
                    <option value="ay">{tekrarAdi("ay", form.tarih)}</option>
                  </select>
                </Alan>
                {form.tekrar !== "yok" && <Alan etiket="Son ödeme tarihi"><input type="date" value={form.tekrarBitis} min={form.tarih} onChange={(e) => setForm({ ...form, tekrarBitis: e.target.value })} /></Alan>}
              </div>
            ) : form.seriId ? <p className="not">↻ Tekrarlanan ödeme ({tekrarAdi(form.tekrar, form.tarih).toLowerCase()}). Buradaki değişiklik yalnız bu günü değiştirir.</p> : null}
            {!form.id && form.tekrar !== "yok" && <p className="not">Toplam <b>{tekrarSayisi(form)}</b> ödeme oluşur, her biri kendi gününde ayrı görünür ve ayrı ödenir.
              {form.tekrar === "ay" && new Date(form.tarih).getDate() > 28 ? " Bu gün olmayan aylarda ödeme ayın son gününe düşer." : ""}</p>}
            <Alan etiket="Açıklama"><input value={form.aciklama} disabled={kilitli} onChange={(e) => setForm({ ...form, aciklama: e.target.value })} /></Alan>
            <p className="not">{form.serbest ? "Serbest satır yalnız listede durur." : form.sekil === "kart" ? "Yukarıdan ödemenin yapıldığı kartı seçin. Kredi kartı ödemesi listede işaretlenir, Mikro'ya yazılmaz."
              : form.sekil === "havale" ? "Öde: seçilen bankadan cariye havale (tediye makbuzu) olarak Mikro'ya yazılır."
              : form.sekil === "nakit" ? "Öde: seçilen kasadan cariye ödeme fişi olarak Mikro'ya yazılır." : "Öde: banka hesabından firma çeki, çek çıkış bordrosuyla cariye verilir."}</p>
            <div className="dugmeler">
              <button className="ikincil" onClick={() => setForm(null)}>Kapat</button>
              {form.id && !kilitli && <button className="ikincil" disabled={mesgul} onClick={() => sil()}>Sil</button>}
              {form.id && form.seriId && !kilitli && <button className="ikincil" disabled={mesgul} onClick={() => sil(true)}>Bu ve sonrakileri sil</button>}
              {!kilitli && <button className="ikincil" disabled={mesgul} onClick={() => kaydet()}>Kaydet</button>}
              {!kilitli && (form.id || form.tekrar === "yok") && <button disabled={mesgul} onClick={ode}>{form.serbest || form.sekil === "kart" ? "Ödendi işaretle" : "Öde ve Mikro'ya işle"}</button>}
            </div>
            {kilitli && form.id && <p className="not">{(liste.veri ?? []).find((o) => o.id === form.id)?.mikroSira != null ? `Mikro evrak no: ${(liste.veri ?? []).find((o) => o.id === form.id)?.mikroSira}` : "Mikro'ya yazılmadı."}</p>}
          </aside>
        )}
      </div>
    </section>
  );
}
