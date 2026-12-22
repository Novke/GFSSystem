# Podaci o učenju — događaji, presretač i pravilo upisa
Pročitaj kad: menjaš beleženje događaja učenja (`dogadjaji_ucenja`, V34), `DnevnikUcenja`, `NalogPresretac`, validaciju `detalj`/`uredjaj` ili kill switch `gfs.ucenje.belezi`.

## Podaci o učenju (beleženje za analizu nastave)

Branch `feature/podaci-o-ucenju` in all three repos (plan item `T23`). Spec: deploy repo `docs/superpowers/specs/2026-12-04-podaci-o-ucenju-design.md`
(revision 9.12.2026: every event with its exact time plus one summary per visit). Why: at the end of a semester and **year over year**, per student,
subject and generation, Novica wants to relate how students follow the course and work at home (account visits, presentations and exam preparations,
files, practice, app and push) to test results and grades, and to see how his materials grew. Novica's rule is "za sad samo prikupljaj": **this release
only writes**, there is no screen, report, teacher endpoint or MCP tool for this data. Package `ucenje` in `entity`, `repository`, `service`, `rest`,
`dto`, plus `config/UcenjeConfig`. Migration **`V34__podaci_o_ucenju.sql`** (the plan said V33, but `V33__otkucaj_smene` took it on staging; the number is
fixed at the merge, see `docs/agenti/baza-i-migracije.md`).
- **Tables (V34, idempotent, additive):** `dogadjaji_ucenja` (one row per event: `student_id` FK `ON DELETE CASCADE`, `vreme` datetime(3) from the `Clock`
  truncated to ms, `vrsta` varchar(30) = `VrstaDogadjaja`, `predmet_id` without FK (derived by the server), `objekat_id`, `detalj` varchar(40) short label,
  `uredjaj` = `UredjajUcenja` `TELEFON` | `RACUNAR` | `UCIONICA` | null; indexes `(student_id, vreme)` and `(vrsta, objekat_id)`), `posete_ucenja` (one row
  per (student, `poseta`), `UNIQUE(student_id, poseta)`, `poseta` is `utf8mb4_bin`; `vrsta` = `VrstaPosete` `PREZENTACIJA` | `HTML` | `VEZBANJE` |
  `REZULTAT_TESTA`, `predmet_id`, `objekat_id`, `pocetak`, `poslednji_signal`, `aktivno_sekundi`, `ukupno_sekundi`, `slajdova_ukupno`, `slajdova_vidjeno`,
  `najdalji_slajd`, `vidjeni_slajdovi` and `otkriveni_tacni` (MySQL `json` lists of slide ids; MySQL returns them normalized as `[1, 2]`, so parse them,
  never compare the text), `tacnih_otkriveno` (the size of the merged `otkriveni_tacni` list, i.e. **distinct slides whose correct answer the
  student opened**, not the number of reveals: opening the same answer again counts nothing), `rezim` `PREGLEDAC` | `APLIKACIJA`, `uredjaj`),
  `stanje_materijala` (one row per subject and week, `UNIQUE(predmet_id, nedelja)`, FK `ON DELETE CASCADE` on the subject, `upisano` datetime(3) NOT
  NULL default the current time: when the job wrote or last refreshed the row, from the `Clock`) and nullable `vezbanja` columns `nivo`, `razlog`, `prva_provera`,
  `poslednja_provera`, `resenje_vreme`, `prvo_uneto` varchar(2000). Enum columns are varchar with `@Enumerated(STRING)` + `@JdbcTypeCode(VARCHAR)`.
- **What never goes in:** IP, User-Agent (only read to guess the device), name, index, mail or free text: the new tables carry only `student_id`.
  The one exception is `vezbanja.prvo_uneto`, the student's own answer to a practice task as he typed it (spec 4.7 excludes only text typed outside
  a task answer).
  Teacher requests (the `gfs_nastavnik` cookie wins over `gfs_student`, so there is no student identity), MCP and anonymous requests are never recorded.
  Quick-poll votes are never joined with this data (spec 4.7). Deleting a student deletes his rows.
- **Event kinds and where they are written.** All server kinds are written on existing routes after the service returned successfully, so a 404,
  403, 409 or 400 writes nothing: `PREDMET` = `GET /public/nalog/predmeti/{id}/prezentacije` (Materijali, the default tab of the subject page; object =
  subject), `PREZENTACIJA` = `GET /public/nalog/prezentacije/{id}`, `MOJI_ZADACI` and `OCENA` = `GET .../predmeti/{id}/moji-zadaci|ocena` (object = subject),
  `REZULTAT_TESTA` = `GET /public/nalog/testovi/{id}/rezultat` **only with `?pregled=1`** (sent by the result page opened on purpose; the screen right after
  submitting in the classroom and its polling do not send it; the answer is the same either way, a non-boolean value is the usual 400 `Neispravan
  parametar: pregled.`), `FAJL` / `HTML` / `FAJL_MEJL` = download, `/prikaz` and `/mejl` of `NalogFajloviRest` (object = `fajlovi_prezentacije.id`),
  `FAJL_KOD` = `GET /public/fajlovi/{kod}/{fajlId}` only when the browser has a student session (guests and the teacher leave nothing; the list is not
  recorded), `PUSH_UKLJUCEN` / `PUSH_ISKLJUCEN` = `PUT` / `DELETE /public/nalog/push` (`?sinhronizacija=1`, sent by the front's silent re-sync of an
  existing browser subscription, gives `detalj = sinhronizacija`, so analysis can tell it from the student's own switch; otherwise `detalj` null). The
  front reports only `APLIKACIJA_INSTALIRANA`, `APLIKACIJA` (account opened from the installed app, once a day per device by the front's rule) and
  `OBAVESTENJE_DODIR` (from the service worker's `notificationclick`) through **`POST /public/nalog/dogadjaj {vrsta, detalj?}`**
  (`DnevnikUcenja.SA_FRONTA`; any other kind is 400, the front never writes what the server records). `predmet_id` comes from the object
  (`DnevnikUcenja.predmetObjekta`: the subject itself, presentation, file -> presentation, test; null for the kinds without an object). Practice draws
  are no event: they live in `vezbanja`.
  - **`NALOG`** (`NalogPresretac`, a `HandlerInterceptor` on `/public/nalog/**` registered by `UcenjeConfig`; not a bean, so `@WebMvcTest` slices have
    none): written in `afterCompletion` only for a 2xx without an exception and a student session that is not a computer session
    (`StudentAutentikacija.racunar()`), **at most once per 10 min per device** (`uredjajId`, in memory per backend: a restart can let one extra row
    through; the time of the *attempt* is kept, so a failed write or `belezi=false` also blocks the device for 10 min; entries older than 1 h are dropped
    on the way). Paths under `NalogPresretac.IZUZETO` never count: `/cas`, `/ankete`, `/obavestenja`, `/testovi`, `/racunar`, `/kod`, `/prijava`, `/pomoc`,
    `/stanje` (spec 4.1: polling in class or test, login) and `/poseta`, `/dogadjaj` (measuring traffic such as a summary sent on `pagehide` after leaving
    is no visit); exact prefix or prefix + `/` (`/cas` does not cover `/casovi`). Uživo (`/public/uzivo/**`, `/public/ws`), the board files
    (`/public/fajlovi`, front `/f`) and `/public/upis` are outside `/public/nalog` and never make `NALOG`.
  - **`detalj`** is never free text: `DnevnikUcenja.ocistiDetalj` accepts only `[a-z0-9_-]{1,40}`, then removes **every** digit and after that
    only the leading and trailing dashes (`otkazan-123` -> `otkazan`, `a1b` -> `ab`, `a-1-b` -> `a--b`); an empty result or anything else is null.
    For `OBAVESTENJE_DODIR` it is the **kind of the student's bell row, lower-cased** (`otkazan_cas`): the service
    worker reads it from the new optional last field `vrsta` of the push JSON (`PushPoruka.vrsta`, name of `VrstaStudentskogObavestenja`, set by
    `StudentskaObavestenja` for bell pushes). The student's test push (`POST /public/nalog/push/proba`, `PushTekstovi.proba(true)`) carries
    `vrsta = PROBA`, so its tap is recorded with `detalj = proba` (the release phone check can use it); teacher pushes, the teacher's test push included,
    have no `vrsta` and their JSON is byte for byte as before. The push tag (`oznaka`) is not used, because tags like `cas-...` cover both "otkazan"
    and "ipak se održava". The two other front kinds never keep a `detalj`.
  - **`uredjaj`** (`UredjajIzZahteva`): a computer session (way `RACUNAR`) -> `UCIONICA`; `Sec-CH-UA-Mobile: ?1` or `Mobi` in `User-Agent` -> `TELEFON`;
    either header otherwise -> `RACUNAR`; neither -> null.
- **Write rule (`DnevnikUcenja.zabelezi(vrsta, objekatId, detalj)`):** called **only from controllers (or the interceptor) after the service returned,
  outside any transaction**; the student comes only from the session. The insert is `UpisUcenja.upisi`, its own `REQUIRES_NEW` transaction with a
  **2 s timeout**, so each write waits for a locked table about 2 s at most. One request can make two writes (the object's event and `NALOG` from the
  interceptor), so the writes can add about 4 s; the `predmetObjekta` read before the insert and a wait for a pooled connection are **not** bounded
  by that timeout.
  It **never throws and never changes the student's answer** (a failing write gives the same status and body); a failure is one WARN with the
  kind, the exception class and the `SQLState` of the deepest `SQLException`, never the exception message (it can carry values).
  Called inside a caller's transaction it defers the insert to `afterCommit` (none on rollback); that is only a safety net, because the request
  then holds two pooled connections (Hikari 10). **Kill switch `gfs.ucenje.belezi`** (default `true`; `false`, e.g. env
  `GFS_UCENJE_BELEZI=false` passed to the container, needs no rebuild) stops every event and visit write; the new `vezbanja` columns keep filling (they
  are part of the practice write), and `stanje_materijala` does not depend on it.
