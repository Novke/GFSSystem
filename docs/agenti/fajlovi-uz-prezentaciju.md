# Fajlovi uz prezentaciju, priprema za ispit i HTML materijali
Pročitaj kad: menjaš fajlove za studente (`V26`), kodove fajlova na času/MCP-u, pripremu za ispit (`V31`, pravilo b) ili prikaz HTML materijala u pregledaču.

## Fajlovi uz prezentaciju

Files for students (DOCX, XLSX, PPTX, PDF, ZIP, HTML; medium kind `FAJL_PREZENTACIJE`) attached to a presentation, optionally to one slide. Tables `fajlovi_prezentacije`,
`kodovi_fajlova`, `slajdovi_izvodjenja` (Flyway V26). Foundation: `KodoviFajlova` (codes), `PristupFajlovima` (who may see what), `FajlMapper`, `Preuzimanje`
(download headers), `MedijService.sacuvajFajl`. Spec: `docs/superpowers/specs/` ("fajlovi uz prezentaciju"). Pravilo "ko sme da preuzme" je samo u `service/fajlovi/PristupFajlovima` (kod, nalog, mejl).

### Čas, kodovi i MCP
- **Teacher service `service/fajlovi/FajloviPrezentacijeServis`** serves both REST (`rest/fajlovi/FajloviPrezentacijeRest`, ADMIN: `GET|POST /prezentacije/{id}/fajlovi`,
  `PUT /prezentacije/{id}/fajlovi/redosled`, `PUT|DELETE /fajlovi-prezentacije/{id}`, `GET /fajlovi-prezentacije/{id}/sadrzaj`) and the MCP facade `McpFajlovi`.
  At most 30 files per presentation (409/400 messages are constants there), the slide must belong to the same presentation (400), the order must list every id exactly once (400),
  the presentation row is locked (`findByIdForUpdate`). **Unlike slides, files may be edited while the presentation is running** (deliberate deviation: a file is handed out, not
  a part of the run). Deleting a presentation first deletes its files and media (`PrezentacijaService.obrisiZakljucanu`); deleting a slide relies on the FK `SET NULL`, so the file stays with the whole presentation.
- **Run:** `IzvodjenjeService.pokreni` calls `KodoviFajlova.obezbedi(iz)` (one 4-digit code per lecture, a second run of the same lecture gets the same code; a run without a lecture gets its own,
  valid while active) and every slide change writes `slajdovi_izvodjenja` through `upisiPrikaz` next to `temeZaVezbanje.prikazan`. A file attached to a slide reaches students only after that slide was shown.
- **State:** `NastavnickoStanje.fajlovi` (`FajloviSlajda {kod, link, fajlovi[]}` or null), `NastavnickoStanje.fajloviNaTabli` (last field) and `JavnoStanje.fajlovi`
  (`FajlKratko {id, naziv, vrsta, velicina}[]`, empty when none), built by `FajloviStanja.trenutno` (one query for all files of the presentation, filtered in memory, the code query only
  when files exist; the state goes out up to 4 times per second). `fajlovi` is non-null whenever the run is `AKTIVNO`, the view is PRIJAVA or SLAJD, the presentation has any file and
  the code is valid: the list holds the current slide's files plus files without a slide (on PRIJAVA only those), and **may be empty** (the link is there for `K`).
- **Projector bar (`fajloviNaTabli`):** by rule the bar shows on a slide that has its own files, and files without a slide show it only on PRIJAVA and on the first slide (index 0).
  Command `FAJLOVI` (key `K`, console and remote) flips it for the current place (slide id, `null` = PRIJAVA) through the in-memory `FajloviTablaRegistar` (no migration; a backend
  restart falls back to the rule); `IzvodjenjeService.idiNa` (every slide change) and `zavrsi` clear it, `IDI_NA` to the slide already shown does not. `K` without a link (no files, no
  valid code, KRAJ) is 409 `Uz ovu prezentaciju nema fajlova za studente.`. Phones are unchanged (they get the list on every place that has one).
- **Public:** `GET /public/fajlovi/{kod}` (`FajloviCasa`, `Cache-Control: no-store`) and `GET /public/fajlovi/{kod}/{fajlId}` (bytes through `Preuzimanje`), class ANONIMNO in `PristupMatrica`, open-in-view off
  (`OtvorenEntityManagerConfig`). A wrong or expired code is 404 `Kod ne važi. Proveri broj sa table.` and costs one attempt (`VrstaPokusaja.KOD_FAJLOVA`, key = IP); 40 wrong ones in 15 minutes
  is 429 `Previše pogrešnih kodova. Pokušaj ponovo za 15 minuta.` for any code; a correct code costs nothing; a file off the list is the same 404 without an attempt (`FajloviCasaServis`). A number issued in the last 12 h (`kodovi_fajlova.kod`, `vazi_do` after now - 12 h) that has expired or whose lecture ended is 404 without an attempt as well. `FajloviCasaServis` has **no** class-level transaction: it reads in a short readOnly `TransactionTemplate` and records the attempt (`PokusajiServis.zabelezi`, `REQUIRES_NEW`) only after that transaction is closed, so wrong codes never hold two pool connections at once. File changes during a run (add, edit, reorder, delete in `FajloviPrezentacijeServis`) call `PrezentacijaPromene.slajdoviPromenjeni`, so active runs republish (version +1); the run rows are locked only after the bytes are on disk, presentation first. Names: `normalizujNaziv` (manual rename, 400 over 200 code points) and `nazivIzUploada` (file name from disk or MCP: truncated to 200 with the extension kept); both replace path and Windows characters, C0/C1 controls, `\p{Cf}` (bidi such as RLO, ZWJ), `\p{Zl}` and `\p{Zp}` with `_`.
- **MCP (level "slobodno", no card):** `POST /mcp/prilozi` takes the optional `namena` (`prilog` default, `fajl` = `McpFajlovi.sacuvajFajl` -> `FAJL_PREZENTACIJE`, anything else 400; no new path, same daily upload budget).
  Tools `fajlovi_prezentacije {prezentacijaId}`, `dodaj_fajl {serija, prezentacijaId, medijId, slajdId?, naziv?}` (medium must be unbound `FAJL_PREZENTACIJE`, else 409; not idempotent),
  `izmeni_fajl {serija, fajlId, naziv, slajdId|null}`, `obrisi_fajl {serija, fajlId}`; the `prezentacija` overview carries `brojFajlova` per slide (and `fajloviUzCeluPrezentaciju`);
  `vodic` topic `pitanja` describes the flow. The new service methods are listed in `McpOpsegTest.DOZVOLJENE_METODE`, the facade in `McpFasadeTest`, the tools in `McpAlatiTest`.
- **Tests:** `FajloviPrezentacijeIT` (also the bar rule and `K`), `PublicFajloviRestIT`, `FajloviAlatiDbTest` (helpers `FajloviPodaci`, `PomerljivSatConfig`); run only against the throwaway MySQL on 3307.

### Nalog i mejl
- **Nalog (STUDENT, `rest/fajlovi/NalogFajloviRest`, servis `NalogFajlovi`):** `GET /public/nalog/predmeti/{id}/fajlovi` -> `List<FajloviPrezentacije>` (prezentacije koje nalog otvara i imaju fajl, od najnovije održane; predmet koji student ne sluša je 404 `Nije pronađeno.`),
  `GET /public/nalog/fajlovi/{id}` -> preuzimanje kroz `Preuzimanje` (zaglavlja iz spec-a 5.1), `POST /public/nalog/fajlovi/{id}/mejl` -> 202 `{"poslatoNa":"a***@gmail.com"}`. Pravilo naloga: (a) završeno izvođenje prezentacije sa nekom od studentovih grupa za predmet **ili** (b) prezentacija je priprema za ispit (vidi "Priprema za ispit" ispod); tada su **svi** fajlovi prezentacije vidljivi, i oni uz slajd koji nikad nije prikazan (pravilo slajdova u `pregled` se ne menja). Strano, nepostojeće ili izvođenje u toku (bez oznake ispita) je isti 404.
- `PregledPrezentacije.fajlovi` (poslednje polje, `List<FajlKratko>`): `PristupFajlovima.zaNalogPrezentacije`, prazno kad pravilo naloga ne važi.
- **Mejl (`MejlFajlova`):** dozvoljen kad važi pravilo naloga **ili** je fajl na važećem kodu (`naVazecemKodu`, uživo na času), inače 404. Redom: 404, 409 `U GFS-u nemaš upisan mejl. Javi se nastavniku.`, 503 `Slanje mejla trenutno ne radi.` (nema SMTP-a), 429 `Već si poslao dosta fajlova. Pokušaj ponovo za sat.` (10 na sat ili 20 dnevno po studentu, `VrstaPokusaja.MEJL_FAJLA`, ključ `s<id>`), 429 `Danas je poslato previše fajlova mejlom. Preuzmi fajl na računaru.` (150 dnevno ukupno, ključ `*`). Dva pokušaja (student i ukupno) se upisuju u istoj kratkoj transakciji pre slanja (neuspeh slanja ne vraća kvotu); greške 409/503 ništa ne troše. Posle commit-a zadatak ide na `mejlStudentimaIzvrsilac` (ne `mejlIzvrsilac`); pun red je 503. **Bajtovi se čitaju tek u izvršiocu** (`MedijService.bajtovi`), da red od 500 poruka ne drži do 5 GB u memoriji; obrisan fajl je samo zapis u logu. Mejl ide samo na `studenti.email` tog studenta; ništa što je student ukucao ne ulazi u tekst.
- **Mejl sa prilogom:** `MejlPoruka(za, naslov, telo, html, prilozi)` (`MejlPoruka.Prilog(naziv, mime, sadrzaj)`; stari konstruktori ostaju, `toString` ne ispisuje adresu, telo ni priloge). `SmtpMejlServis` sa prilozima pravi `multipart/mixed` (telo = tekst ili `multipart/alternative`, pa prilozi sa `Content-Disposition: attachment` i imenom po RFC 2231); bez priloga je poruka nepromenjena. Tekst: `MejlPoruke.fajl` (naslov konstantan "Fajl sa časa", u telu ime fajla, predmet i prezentacija).
- Testovi: `NalogFajloviIT` (MockMvc, `LazniMejlServis`, `PomerljivSatConfig`), `SmtpMejlServisTest` (MIME), `PristupMatricaTest`.

### Priprema za ispit (V31, pravilo b)

Od V38 priprema može imati tip testa (treći, opcioni ključ `tipTestaId` u istom `PATCH`-u; polja `ispitTipTesta`, `ispitVidljiv`) i tada se vidi
tek kad je ispit tog tipa najavljen: `docs/agenti/zakazivanje-ispita.md`.
Spec: deploy repo `docs/superpowers/specs/2026-12-07-materijali-ispiti-design.md` (odeljci 3-6; front: Materijali -> Časovi · Ispiti · Vežbanje).
- **Model:** nullable `prezentacije.ispit` varchar(80) (naziv ispita, npr. "1. kolokvijum"; `null` = prezentacija sa časa) i `prezentacije.ispit_datum` date (samo uz `ispit`).
  `PrezentacijaInfo`/`PrezentacijaDetails` nose `ispit`, `ispitDatum` (poslednja polja). Kopija (`dupliraj`) oznaku **ne** nosi.
- **Nastavnik:** ADMIN `PATCH /prezentacije/{id}/ispit`, telo `IspitCmd {"ispit": "..." | null, "datum": "YYYY-MM-DD" | null}`: oba ključa obavezna; višak ključa, `ispit` koji nije
  string (`TekstDeserializer`) i `datum` koji nije string `YYYY-MM-DD` (`DatumDeserializer`, strogo ISO, bez broja dana i niza) su 400 `Neispravan format podataka.`. Provera u
  `utility/Ispit.proveri`: trim, 1-80 znakova (code point-a) inače 400 `Naziv ispita mora imati od 1 do 80 znakova.`; `ispit: null` uklanja oznaku, a datum tada mora biti `null`
  (400 `Datum ispita ide samo uz naziv ispita.`); datum van 2000-2100 je 400 `Datum ispita mora biti između 2000. i 2100. godine.`. `PrezentacijaService.postaviIspit` kao
  `postaviVezbu`: zaključava samo red prezentacije, radi i dok se izvodi, ne menja `izmenjeno`, vraća `PrezentacijaInfo`.
- **Pravilo b (`PristupFajlovima`, jedino mesto):** student sme sve fajlove prezentacije P predmeta X kad sluša X (grupe za X neprazne) i (a) postoji završeno izvođenje P sa
  nekom njegovom grupom ili (b) P ima `ispit`. Važi za spisak, preuzimanje, prikaz HTML-a i mejl sebi (sve kroz `smeNalog`/`zaNalog`); kod sa table (`/f/<kod>`), mejl uživo i
  slajdovi se **ne** menjaju (`IstorijaStudenta.prezentacije`/`pregled` i dalje samo po `prikazani_slajdovi`, neodržana priprema je 404 na pregledu). Skidanje oznake odmah vraća pravilo a.
- **Student API (bez novih putanja):** `FajloviPrezentacije` i `PrezentacijaStudenta` nose `vezba`, `ispit`, `ispitDatum` (poslednja polja); u `FajloviPrezentacije` je `odrzana`
  `null` za pripremu koja grupama studenta još nije održana. Redosled spiska (`FajlPrezentacijeRepository.NALOG_REDOSLED`, zajednički za `zaNalog` i `otvorene`): održane od najnovije
  (pa id opadajuće, kao pre V31), zatim neodržane pripreme po `ispit_datum` (bez datuma na kraju), pa id rastuće. `PristupFajlovima.otvoreneZaNalog` (ranije `odrzaneZaNalog`).
- **MCP:** `izmeni_prezentaciju` prima `ispit` i `ispitDatum` (merge patch po poljima: izostavljeno ostaje, `ispit: null` skida i datum, `ispitDatum: null` briše samo datum; datum
  se čita kroz `McpPatch.datum`, neispravan je 400 `Neispravan parametar: ispitDatum (datum, npr. 2026-12-09).`); kao ostale Klodove izmene prezentacije 409 dok se izvodi i bez
  istorije (nema je ni za naziv/opis). `prezentacije` (lista `PrezentacijaInfo`) i `prezentacija` (`McpPrezentacijaPregled`, samo kad postoji) ih prikazuju; `vodic` `pitanja` jedna rečenica.
- **Tests:** `IspitTest`, `PrezentacijaRestTest` (strogo telo), `PrezentacijaRedosledDbTest` (V31 idempotentno, `postaviIspit`), `PristupFajlovimaIT` i `NalogFajloviIT` (pravilo b:
  sopstvena i dodatna grupa vide odmah, student koji predmet ne sluša i student drugog predmeta ne, skidanje oznake, redosled, preuzimanje/prikaz/mejl, slajdovi ostaju zatvoreni),
  `PrezentacijaAlatiDbTest` (MCP), `PristupMatricaTest` snimak.

### HTML materijali (prikaz u pregledaču)
Spec: deploy repo `docs/superpowers/specs/2026-12-05-html-materijali-design.md`. **No migration:** HTML is one more kind of `FAJL_PREZENTACIJE`, the kind is still derived from the extension and the bytes.
- **Recognition (`MedijService.tipFajla`, `jeHtmlDokument`):** extension `.html`/`.htm` **and** content: strict UTF-8 (optional BOM), no C0 control other than whitespace and no DEL, and after leading whitespace
  `<!doctype html` or `<html` (any case) followed by `>` or whitespace (so `<htmlx>` is not HTML). Anything else with that extension, and HTML bytes under any other extension, is the usual 400
  (`Dozvoljeni fajlovi: DOCX, XLSX, PPTX, PDF, ZIP i HTML.`). MIME is the constant `MedijService.MIME_HTML` (`text/html; charset=utf-8`), `vrstaFajla` gives `HTML`. The multipart path reads the
  whole file only for `.html`/`.htm` (the others still check 12 header bytes); the limit stays 10 MB. `MedijService.jeHtml(Fajl)` = kind `FAJL_PREZENTACIJE` and MIME `MIME_HTML`.
- **Download is unchanged** (`Preuzimanje.odgovor`: `attachment`, `nosniff`, `CSP: sandbox`, `no-store`), also on `/f/<kod>` and for mail to self. `/public/mediji/{uuid}` stays 404 for every `FAJL_PREZENTACIJE`.
- **Prikaz (inline), two paths, both only for HTML (another kind is 404 `Nije pronađeno.`):** STUDENT `GET /public/nalog/fajlovi/{id}/prikaz` (same rule as the download, `NalogFajlovi.zaPreuzimanje`)
  and ADMIN `GET /fajlovi-prezentacije/{id}/prikaz` (teacher looks before students do). Headers are set in one place, `Preuzimanje.prikaz`: `Content-Type: text/html; charset=utf-8` (Tomcat writes it without the space),
  `Content-Disposition: inline` (same name encoding as the download), `nosniff`, `Content-Security-Policy` = `Preuzimanje.CSP_PRIKAZA`
  (`sandbox allow-scripts; default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; font-src data:; media-src data:; base-uri 'none'; form-action 'none'; frame-ancestors 'self'`;
  `frame-ancestors 'self'` is an addition to the spec: only a GFS page may frame the material, and browsers then skip the host nginx `X-Frame-Options: SAMEORIGIN`, which the HTML standard compares with the sandbox's opaque origin),
  `Referrer-Policy: no-referrer`, `Cache-Control: private, no-store`. Why it is safe: `sandbox` without `allow-same-origin` gives the document an opaque origin (in the front's iframe and when opened
  alone in a tab), so its scripts see no cookies, no `localStorage` and not the page around it; `/api/*` from an opaque origin carries no `SameSite=Lax` cookie, CORS does not release the answer and
  `ProveraPoreklaFilter` refuses writes (Origin `null`); `default-src 'none'` blocks every external resource and every network request. The protection is the header, not trust in the author.
  **Never** add `allow-same-origin`, `allow-forms`, `allow-popups` or `allow-top-navigation` to `CSP_PRIKAZA`, and never serve `FAJL_PREZENTACIJE` inline by any other path.
- Tests: `MedijServiceFajlTest` (recognition), `PreuzimanjeTest` (exact headers), `PublicMedijRestTest` (HTML stays 404 on `/public/mediji`), `NalogFajloviIT` (both prikaz paths: headers, foreign/non-HTML/
  missing/run in progress 404, anonymous 401, student on the teacher path 403), `PristupMatricaTest` snapshot.
