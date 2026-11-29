import { useState } from "react";
import { api, saat } from "../api";
import { Alan, Durum, useVeri } from "../ortak";

type Kullanici = { id: number; kullaniciAdi: string; adSoyad: string; rol: string; depoNo: number | null; aktif: boolean; sonGiris: string | null; yetkiler: string[] };
type Yetki = { kod: string; ad: string };
type Ajan = { id: number; ad: string; depoNo: number; aktif: boolean; sonGorulme: string | null };
type Yazici = { id: number; ad: string; tur: string; dil: string; depoNo: number; ajanAdi: string };
type Depo = { no: number; ad: string };
type Ag = { depoNo: number; aralik: string; aciklama: string | null };
type Cihaz = { id: number; cihazId: string; kod: string; model: string; ad: string | null; durum: "bekliyor" | "onayli" | "engelli";
  ilkGorulme: string; sonGorulme: string | null; sonIp: string | null; sonKullanici: string | null; onaylayan: string | null; onayZamani: string | null };
const CIHAZ_DURUM = { bekliyor: "⏳ Onay bekliyor", onayli: "✓ Onaylı", engelli: "✕ Engelli" };
type Konum = { ip: string; kontrol: boolean; depoNo: number | null; depoAdi: string | null };

const ROLLER: Record<string, string> = { admin: "Yönetici (her şey)", merkez: "Merkez personeli (tüm depolar)", magaza: "Mağaza personeli (tek depo)" };
const BOS = { id: 0, kullaniciAdi: "", adSoyad: "", rol: "merkez", depoNo: 1 as number | null, aktif: true, sifre: "", yetkiler: [] as string[] };

export default function Yonetim() {
  const kullanicilar = useVeri<Kullanici[]>("/api/kullanicilar");
  const ajanlar = useVeri<Ajan[]>("/api/yonetim/ajanlar");
  const yazicilar = useVeri<Yazici[]>("/api/etiket/yazicilar");
  const depolar = useVeri<Depo[]>("/api/depolar");
  const yetkiler = useVeri<Yetki[]>("/api/kullanicilar/yetkiler");
  const aglarVeri = useVeri<Ag[]>("/api/kullanicilar/aglar");
  const konum = useVeri<Konum>("/api/giris/konum");
  const cihazlar = useVeri<Cihaz[]>("/api/kullanicilar/cihazlar");
  const [cihazAd, setCihazAd] = useState<Record<number, string>>({});
  const cihazKaydet = (c: Cihaz, durum: Cihaz["durum"]) =>
    yap(() => api.put(`/api/kullanicilar/cihazlar/${c.id}`, { ad: cihazAd[c.id] ?? c.ad ?? "", durum }), () => cihazlar.yenile());
  const onayliVar = !!cihazlar.veri?.some((c) => c.durum === "onayli");
  const [aglar, setAglar] = useState<Ag[] | null>(null);
  const agListe = aglar ?? aglarVeri.veri ?? [];
  const agDegis = (i: number, a: Partial<Ag>) => setAglar(agListe.map((x, j) => (j === i ? { ...x, ...a } : x)));
  const yetkiAdi = (kod: string) => yetkiler.veri?.find((y) => y.kod === kod)?.ad ?? kod;
  const yetkiDegis = (kod: string, var_: boolean) =>
    setK({ ...k, yetkiler: var_ ? [...k.yetkiler, kod] : k.yetkiler.filter((x) => x !== kod) });
  const [k, setK] = useState(BOS);
  const [ajan, setAjan] = useState({ ad: "", depoNo: 1 });
  const [yeniAnahtar, setYeniAnahtar] = useState<{ ad: string; anahtar: string } | null>(null);
  const [y, setY] = useState({ ajanId: 0, ad: "", windowsYaziciAdi: "", tur: "etiket", dil: "TSPL" });
  const [mesaj, setMesaj] = useState<string | null>(null);
  const depoAdi = (n: number | null) => depolar.veri?.find((d) => d.no === n)?.ad ?? (n ?? "");

  async function yap(f: () => Promise<unknown>, sonra: () => void) {
    setMesaj(null);
    try { await f(); sonra(); } catch (e) { setMesaj((e as Error).message); }
  }

  const depoSecim = (deger: number | null, degis: (n: number) => void) => (
    <select value={deger ?? ""} onChange={(e) => degis(+e.target.value)}>
      {depolar.veri?.map((d) => <option key={d.no} value={d.no}>{d.no} · {d.ad}</option>)}
    </select>
  );

  return (
    <section>
      <header className="sayfa-baslik"><h1>Yönetim</h1></header>
      {mesaj && <div className="uyari hata">{mesaj}</div>}

      <div className="blok">
        <h2>Kullanıcılar</h2>
        <p className="not">Bu kullanıcılar Mikro kullanıcısı değildir; panel ve el terminali girişi içindir. Yönetici her şeyi yapar. Diğer kullanıcılar yalnız işaretlenen ekranları görür; mağaza personeli ayrıca yalnız kendi deposuyla çalışır. Değişiklik kullanıcıya en geç 30 saniyede yansır, pasife alınan kullanıcının oturumu hemen kapanır.</p>
        <form className="filtre" onSubmit={(e) => {
          e.preventDefault();
          const govde = { ...k, depoNo: k.rol === "magaza" ? k.depoNo : null, sifre: k.sifre || null,
                          yetkiler: k.rol === "magaza" ? k.yetkiler.filter((y) => y !== "ciro") : k.yetkiler };
          yap(() => (k.id ? api.put(`/api/kullanicilar/${k.id}`, govde) : api.post("/api/kullanicilar", govde)), () => { setK(BOS); kullanicilar.yenile(); });
        }}>
          <Alan etiket="Kullanıcı adı"><input required value={k.kullaniciAdi} onChange={(e) => setK({ ...k, kullaniciAdi: e.target.value })} /></Alan>
          <Alan etiket="Ad soyad"><input required value={k.adSoyad} onChange={(e) => setK({ ...k, adSoyad: e.target.value })} /></Alan>
          <Alan etiket="Kullanıcı tipi">
            <select value={k.rol} onChange={(e) => setK({ ...k, rol: e.target.value })}>{Object.entries(ROLLER).map(([r, a]) => <option key={r} value={r}>{a}</option>)}</select>
          </Alan>
          {k.rol === "magaza" && (
            <Alan etiket="Mağaza">
              <select value={k.depoNo ?? ""} onChange={(e) => setK({ ...k, depoNo: e.target.value === "" ? null : +e.target.value })}>
                <option value="">Cihazın ağından (IP) belirlensin</option>
                {depolar.veri?.map((d) => <option key={d.no} value={d.no}>{d.no} · {d.ad}</option>)}
              </select>
            </Alan>
          )}
          {k.rol !== "admin" && (
            <fieldset className="yetkiler">
              <legend>Yetkiler</legend>
              {yetkiler.veri?.map((y) => {
                const yasak = k.rol === "magaza" && y.kod === "ciro";
                return (
                  <label key={y.kod} className="kutu" title={yasak ? "Günün cirosu tüm mağazaları gösterir" : undefined}>
                    <input type="checkbox" disabled={yasak} checked={!yasak && k.yetkiler.includes(y.kod)} onChange={(e) => yetkiDegis(y.kod, e.target.checked)} /> {y.ad}
                  </label>
                );
              })}
            </fieldset>
          )}
          <Alan etiket={k.id ? "Yeni şifre (boş: değişmez)" : "Şifre (en az 8)"}><input type="password" value={k.sifre} minLength={k.id ? 0 : 8} onChange={(e) => setK({ ...k, sifre: e.target.value })} /></Alan>
          <label className="kutu"><input type="checkbox" checked={k.aktif} onChange={(e) => setK({ ...k, aktif: e.target.checked })} /> Aktif</label>
          <button type="submit">{k.id ? "Kaydet" : "Ekle"}</button>
          {k.id !== 0 && <button type="button" className="ikincil" onClick={() => setK(BOS)}>Vazgeç</button>}
        </form>
        <Durum hata={kullanicilar.hata} yukleniyor={kullanicilar.yukleniyor} />
        <table>
          <thead><tr><th>Kullanıcı</th><th>Ad soyad</th><th>Tip</th><th>Mağaza</th><th>Yetkiler</th><th>Durum</th><th>Son giriş</th><th></th></tr></thead>
          <tbody>
            {kullanicilar.veri?.map((u) => (
              <tr key={u.id}>
                <td>{u.kullaniciAdi}</td><td>{u.adSoyad}</td><td>{ROLLER[u.rol] ?? u.rol}</td><td>{u.depoNo ? depoAdi(u.depoNo) : u.rol === "magaza" ? "Ağdan (IP)" : ""}</td>
                <td className="yetki-ozet">{u.rol === "admin" ? "Hepsi" : u.yetkiler.map(yetkiAdi).join(", ")}</td>
                <td>{u.aktif ? "Aktif" : "Pasif"}</td><td>{saat(u.sonGiris)}</td>
                <td><button className="ikincil" onClick={() => setK({ ...u, sifre: "" })}>Düzenle</button></td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      <div className="blok">
        <h2>Mağaza ağları (el terminali girişi)</h2>
        <p className="not">
          Her mağazanın VPN ağını yazın: <code>192.168.1.XX</code>, <code>192.168.1.0/24</code>, <code>192.168.1.10-192.168.1.50</code> ya da tek IP.
          En az bir ağ tanımlanınca el terminali yalnız bu ağlardan girebilir ve hangi mağazada olduğu IP'sinden anlaşılır. Mağaza personeli
          kendi mağazasının ağı dışından (panel dahil) giremez. Merkez ağını "Merkez" olarak ekleyin. Terminal başka ağa geçerse oturumu kapanır.
          Panel girişiniz (yönetici / merkez) bu kontrolden etkilenmez.
        </p>
        {konum.veri && <p className="bilgi">Bu bilgisayarın sunucuya göründüğü IP: <b>{konum.veri.ip}</b>{konum.veri.kontrol ? ` · ${konum.veri.depoAdi ?? "tanımlı ağ değil"}` : ""}</p>}
        <table>
          <thead><tr><th>Mağaza</th><th>IP aralığı</th><th>Açıklama</th><th></th></tr></thead>
          <tbody>
            {agListe.length === 0 && <tr><td colSpan={4} className="bos">Ağ tanımlı değil: kontrol kapalı, terminal her ağdan girebilir.</td></tr>}
            {agListe.map((a, i) => (
              <tr key={i}>
                <td>
                  <select value={a.depoNo} onChange={(e) => agDegis(i, { depoNo: +e.target.value })}>
                    <option value={0}>Merkez</option>
                    {depolar.veri?.map((d) => <option key={d.no} value={d.no}>{d.no} · {d.ad}</option>)}
                  </select>
                </td>
                <td><input value={a.aralik} placeholder="192.168.1.XX" onChange={(e) => agDegis(i, { aralik: e.target.value })} /></td>
                <td><input value={a.aciklama ?? ""} onChange={(e) => agDegis(i, { aciklama: e.target.value })} /></td>
                <td><button className="sil" title="Sil" onClick={() => setAglar(agListe.filter((_, j) => j !== i))}>×</button></td>
              </tr>
            ))}
          </tbody>
        </table>
        <div className="kaydet">
          <button className="ikincil" onClick={() => setAglar([...agListe, { depoNo: depolar.veri?.[0]?.no ?? 1, aralik: "", aciklama: "" }])}>+ Ağ ekle</button>
          <button disabled={aglar == null} onClick={() => yap(async () => {
            const r = await api.put<{ kayit: number; ip: string; depo: number | null }>("/api/kullanicilar/aglar", agListe.filter((a) => a.aralik.trim()));
            setMesaj(`Kaydedildi: ${r.kayit} ağ.` + (r.kayit ? ` Bu bilgisayar (${r.ip}) ${r.depo == null ? "tanımlı bir ağda değil" : r.depo === 0 ? "merkez ağında" : depoAdi(r.depo) + " ağında"}.` : " Kontrol kapalı."));
          }, () => { setAglar(null); aglarVeri.yenile(); konum.yenile(); })}>Ağları kaydet</button>
        </div>
      </div>

      <div className="blok">
        <h2>Cihazlar (el terminali eşleştirme)</h2>
        <p className="not">
          Terminal uygulaması ilk açıldığında burada <b>onay bekliyor</b> olarak görünür; giriş ekranında bir eşleştirme kodu yazar.
          Kodu karşılaştırıp cihaza bir ad verin ve onaylayın. <b>İlk cihazı onayladığınız andan itibaren</b> yalnız onaylı cihazlar girebilir;
          APK'yı başka bir telefona kuran kişi giriş yapamaz. Engellenen ya da onayı kaldırılan cihazın oturumu en geç 30 saniyede kapanır.
          Uygulama silinip yeniden kurulursa cihaz yeniden onay ister.
        </p>
        {!onayliVar && !!cihazlar.veri?.length && <div className="uyari">Henüz onaylı cihaz yok: kontrol kapalı, her cihaz girebiliyor. Terminallerinizi onaylayınca kontrol açılır.</div>}
        <table>
          <thead><tr><th>Kod</th><th>Ad</th><th>Model</th><th>Son görülme</th><th>Durum</th><th></th></tr></thead>
          <tbody>
            {cihazlar.veri?.length === 0 && <tr><td colSpan={6} className="bos">Henüz cihaz bağlanmadı. Terminalde uygulamayı açınca burada görünür.</td></tr>}
            {cihazlar.veri?.map((c) => (
              <tr key={c.id} className={c.durum === "bekliyor" ? "irs-eksik" : c.durum === "engelli" ? "irs-fazla" : ""}>
                <td><b>{c.kod}</b></td>
                <td><input className="kisa" placeholder="örn. SOLAK-T1" value={cihazAd[c.id] ?? c.ad ?? ""} onChange={(e) => setCihazAd({ ...cihazAd, [c.id]: e.target.value })} /></td>
                <td>{c.model}</td>
                <td>{saat(c.sonGorulme)}<br /><small className="not">{c.sonIp}{c.sonKullanici ? ` · ${c.sonKullanici}` : ""}</small></td>
                <td>{CIHAZ_DURUM[c.durum]}{c.onaylayan && <small className="not"><br />{c.onaylayan}, {saat(c.onayZamani)}</small>}</td>
                <td>
                  {c.durum !== "onayli" && <button onClick={() => cihazKaydet(c, "onayli")}>Onayla</button>}{" "}
                  {c.durum === "onayli" && cihazAd[c.id] != null && <button className="ikincil" onClick={() => cihazKaydet(c, "onayli")}>Adı kaydet</button>}{" "}
                  {c.durum !== "engelli" && <button className="ikincil" onClick={() => window.confirm(`${c.ad ?? c.kod} engellensin mi? Oturumu kapanır.`) && cihazKaydet(c, "engelli")}>Engelle</button>}{" "}
                  <button className="sil" title="Listeden sil (yeniden bağlanırsa onay bekler)" onClick={() => window.confirm("Cihaz listeden silinsin mi?") &&
                    yap(() => api.del(`/api/kullanicilar/cihazlar/${c.id}`), () => cihazlar.yenile())}>×</button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      <div className="blok">
        <h2>Mağaza bilgisayarları (yazdırma programı)</h2>
        <p className="not">Her mağazada yazıcıların USB ile bağlı olduğu bilgisayara ButcemYazdirma kurulur. Buradan eklenince verilen anahtar o bilgisayarın ayar dosyasına yazılır; anahtar bir daha gösterilmez.</p>
        <form className="filtre" onSubmit={(e) => {
          e.preventDefault();
          yap(async () => { const r = await api.post<{ ad: string; anahtar: string }>("/api/yonetim/ajanlar", ajan); setYeniAnahtar(r); },
              () => { setAjan({ ad: "", depoNo: 1 }); ajanlar.yenile(); });
        }}>
          <Alan etiket="Bilgisayar adı (ör. SOLAK-KASA1)"><input required value={ajan.ad} onChange={(e) => setAjan({ ...ajan, ad: e.target.value })} /></Alan>
          <Alan etiket="Mağaza">{depoSecim(ajan.depoNo, (n) => setAjan({ ...ajan, depoNo: n }))}</Alan>
          <button type="submit">Ekle</button>
        </form>
        {yeniAnahtar && <div className="uyari"><b>{yeniAnahtar.ad}</b> anahtarı: <code>{yeniAnahtar.anahtar}</code> (kopyalayın, bir daha gösterilmez)</div>}
        <table>
          <thead><tr><th>Bilgisayar</th><th>Mağaza</th><th>Son görülme</th></tr></thead>
          <tbody>{ajanlar.veri?.map((a) => <tr key={a.id}><td>{a.ad}</td><td>{depoAdi(a.depoNo)}</td><td>{saat(a.sonGorulme) || "Hiç bağlanmadı"}</td></tr>)}</tbody>
        </table>
      </div>

      <div className="blok">
        <h2>Yazıcılar</h2>
        <p className="not">Windows yazıcı adı, mağaza bilgisayarında <code>ButcemYazdirma.exe yazicilar</code> komutunun yazdığı adla birebir aynı olmalı. Xprinter: TSPL, Argox: EPL, Epson/Brother: A4.</p>
        <form className="filtre" onSubmit={(e) => {
          e.preventDefault();
          yap(() => api.post("/api/yonetim/yazicilar", { ...y, ajanId: y.ajanId || ajanlar.veri?.[0]?.id }), () => { setY({ ...y, ad: "", windowsYaziciAdi: "" }); yazicilar.yenile(); });
        }}>
          <Alan etiket="Bilgisayar">
            <select value={y.ajanId || ajanlar.veri?.[0]?.id || ""} onChange={(e) => setY({ ...y, ajanId: +e.target.value })}>
              {ajanlar.veri?.map((a) => <option key={a.id} value={a.id}>{a.ad}</option>)}
            </select>
          </Alan>
          <Alan etiket="Görünen ad"><input required value={y.ad} onChange={(e) => setY({ ...y, ad: e.target.value })} placeholder="Raf yazıcısı" /></Alan>
          <Alan etiket="Windows yazıcı adı"><input required value={y.windowsYaziciAdi} onChange={(e) => setY({ ...y, windowsYaziciAdi: e.target.value })} /></Alan>
          <Alan etiket="Model">
            <select value={y.dil} onChange={(e) => setY({ ...y, dil: e.target.value, tur: e.target.value === "PDF" ? "a4" : "etiket" })}>
              <option value="TSPL">Xprinter XP-470B (TSPL)</option><option value="EPL">Argox OS-214 plus (EPL)</option><option value="PDF">A4 (Epson / Brother)</option>
            </select>
          </Alan>
          <button type="submit" disabled={!ajanlar.veri?.length}>Ekle</button>
        </form>
        <table>
          <thead><tr><th>Ad</th><th>Bilgisayar</th><th>Mağaza</th><th>Tür</th></tr></thead>
          <tbody>{yazicilar.veri?.map((p) => <tr key={p.id}><td>{p.ad}</td><td>{p.ajanAdi}</td><td>{depoAdi(p.depoNo)}</td><td>{p.dil === "PDF" ? "A4" : p.dil}</td></tr>)}</tbody>
        </table>
      </div>
    </section>
  );
}
