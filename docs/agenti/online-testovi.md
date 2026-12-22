# Online testovi (faze 1 i 2)
Pročitaj kad: menjaš online testove, smene (`test_smene`), nadoknadu zastoja (`otkucaj`, V33), unos rešenja, predaju, ocenjivanje ili migraciju V32.

## Online testovi (faze 1 i 2)

Branch `feature/online-testovi` in all three repos. Spec: deploy repo `docs/superpowers/specs/2026-11-28-online-testovi-design.md`, plan and API
contract `docs/superpowers/plans/2026-11-28-online-testovi-faze-1-2.md` (binding for paths, DTO shapes and messages). Flyway **`V32__online_testovi.sql`**.
A test (`testovi.nacin = ONLINE`) is built from a template whose items draw variants from the **TEST** bank of the subject; students take it on the
phone or a lab computer, it is graded automatically into `Polaganje` (still the only source of points), the teacher reviews, corrects the key and
publishes. A paper test is unchanged (`nacin = PAPIR`), and publishing works for it too.
- **Packages:** `entity/test` (`SablonTesta`, `SablonStavka`, `TestStavka`, `TestSmena`, `TestIzbor`, `TestPrimerak`, `TestPrimerakZadatak`,
  `TestDogadjaj`, `TestIspravka` and enums), `repository/test`, `dto/test/online`, `rest/test` (`SablonTestaRest` `/sabloni-testa`, `OnlineTestRest`
  `/test/...online...` and `/test/{id}/objava`, `NalogTestoviRest` `/public/nalog/testovi*`), `service/test`; phase 2 in `entity/prijava/PrijavaRacunara`,
  `service/prijava/PrijavaRacunaraService`, `rest/prijava/RacunarPublicRest`.
- **Pure functions with unit tests:** `BodovanjeZadatka` (points per field, `PO_POLJIMA` or `KONACNO`, `konacnoPriznajeKorake`, partial VISE_TACNIH,
  key corrections; Novica's example C=2, D=3, E=5 konačno -> 5 of 10 is a test), `IzvlacenjeTesta` (one level per item from its `nivoi`, no repeat inside
  a primerak, `istiTip`, GRUPE = every student of a group gets the same variants, POJEDINACNO = each student his own, penalty for variants the student
  had on earlier online tests of the subject). Randomness: the drawing uses `new Random(test.seme)` (seed from the `Random` bean), entry codes and the
  computer number `SecureRandom`.
- **Services:** `SablonTestaService` (templates, `POST /sabloni-testa/provera` = candidates and warnings without saving), `KandidatiTesta` (TEST tree,
  warnings; `KandidatiZadatka.stablo(predmet, Namena)`, PREDAVANJE unchanged), `OnlineTestService` (create, redraw, add/remove student, flow
  `otvori-ulaz` -> `pokreni` -> `zavrsi`, `produzi`, `vrati`, `ponisti`, `prepisivao`, console, expiry), `PolaganjeOnlineTesta` (student),
  `RezultatiOnlineTesta` (results, primerak, manual points, answers grouped per variant, corrections PRIHVATI / PONISTI / KLJUC with undo, publish),
  `OcenjivanjeOnlineTesta` (grades a primerak from its snapshot + valid corrections; manual points win; writes `Polaganje`), `OnlineTestPravila`
  (rules the old `TestService` applies), `IstekTestova` (`@Scheduled`, `gfs.testovi.istek.cron`, default every 15 s, `-` in tests).
- **Snapshots:** each `TestPrimerakZadatak.snimak` (and `TestIzbor`) is a JSON copy of the variant (text SVG, solution SVG, fields, answers, grading,
  max points), so later bank edits never change a written test. Variants on a test are protected by RESTRICT FKs; the bank answers 409
  `Korišćeno na testu; arhiviraj.` before the delete (`VarijantaService`, `GrupaZadatakaService`).
- **Locks:** teacher operations lock the test row (`TestRepository.findByIdForUpdate`), then primerci by id, then variants; student operations lock only
  their primerak (`TestPrimerakRepository.findByIdForUpdate`) and then its polaganje. Never lock the test after a primerak.
- **Time (individual since 2026-12-08, no migration):** everything through `Clock`. Time runs for each student from his entry, and from "Pokreni" for
  whoever entered before it: deadline = `max(usao, pokrenuta) + trajanje + produzenje_min + outage compensation`, computed as `smena.rok` (the **base**
  deadline = "Pokreni" + trajanje + every outage gap) + `max(0, usao - pokrenuta)` + `produzenje_min` (`StanjeTesta.rok`; `null` for a student who
  has not entered). "Pokreni" stays the gate (no tasks before it); entry stays allowed while the smena is open. A save or a submit up to **10 s** after
  the deadline is accepted (`StanjeTesta.TOLERANCIJA_SEKUNDI`), later is 409 `Vreme je isteklo.` and the primerak is closed with what was saved
  (`nacin_predaje = ISTEK`) lazily by the next read and by the job (`TestSmenaRepository.istekle` still prefilters on the base deadline: no individual
  deadline is earlier). The smena closes by itself when the base deadline has passed, every entered primerak is submitted or expired, and no
  not-entered student is still waited for: a not-entered student keeps it open until `smena.rok + his produzenje + 2 h`
  (`StanjeTesta.CEKANJE_NEUSLIH`, so a late student or one doing the other test of the day is never cut off, and the smena never stays open forever;
  "Produži svima" extends it too, "Završi" ends it for everyone). RACUNAR devices of its students then expire in 5 min. DTOs: `StudentKonzole.rokMs` and
  `PolaganjeStudenta.rokMs` are individual, `SmenaTesta.rokMs` is the base deadline, `KonzolaTesta.trajanjeMin` / `najkasnijiRokMs` (latest deadline
  of a working primerak) feed the projector.
- **Nadoknada zastoja (V33, `NadoknadaZastoja`):** prod runs on a spot box that hibernates or cold-boots; time the server was down during a running
  smena is given back automatically. `test_smene.otkucaj` (set by "Pokreni") is the last moment the server was provably alive; the job (`IstekTestova`,
  first thing every tick) and every request on one test (`NadoknadaZastojaConfig` interceptor on `/test/{id}/online/**`, `/test/{id}/objava`,
  `/public/nalog/testovi/{testId}/**`, before the controller, outside the service transaction) refresh it at most every 10 s. A gap > **45 s** moves
  `rok` (the base deadline, so every individual deadline moves with it) by the gap with a compare-and-set UPDATE on the old `otkucaj` (exactly once,
  whoever comes first), logs a WARN and writes event `ZASTOJ` (`+3 min (server nije radio)`) for working primerci; a student who enters after an
  outage also gets that gap (at most the outage length more, never less: the price of keeping no per-primerak column); submitted primerci are never reopened. JDBC only, own short transaction, never inside a service
  transaction (no lock-order inversion, nothing stale in the persistence context; `TestSmena` is `@DynamicUpdate` so an entity save never writes back an old
  `rok`). A transaction that read the smena before the outage (frozen mid-request) sees a stale `otkucaj` (`NadoknadaZastoja.zastoj`) and skips expiry.
  Off when the job is off (`gfs.testovi.istek.cron=-`, all tests; also `gfs.testovi.nadoknada=false`): without a heartbeat every old mark would look like an outage.
- **Student rules (`/public/nalog/testovi/**`, STUDENT):** student and device only from the session; a test that is not online, still in preparation,
  or without his primerak is 404 `Nije pronađeno.`. Tasks only after "Pokreni" and his entry (faza `U_TOKU`). Optional 4-digit entry code (403
  `Pogrešan ulazni kod.`, 10 wrong per primerak per 15 min, then 429). One device: another one gets 409 `Test je otvoren na drugom uređaju.` until it
  sends `preuzmi: true` (event `PREUZEO`). `PUT .../zadaci/{id}` carries `rev` (409 `Zastarela izmena.`), body at most 8 KB read by hand (413
  `Odgovor je predugačak.`), only keys of the field schema (BROJ/TEKST strings up to 200 chars, JEDAN_TACAN an option id, VISE_TACNIH distinct ids,
  stored sorted). Soft signals (`dogadjaj`: NAPUSTIO/VRATIO) never block, at most 500 per primerak. **No student JSON carries `odgovori`, the key,
  `resenjeSvgId` or `tacno` before a publish with `tacni`** (`OnlineTestDbTest` checks the keys; `PoljeRezultata.tacno` and
  `ZadatakRezultataStudenta.resenjeSvgId` are `@JsonInclude(NON_NULL)`, so the keys are absent, not null). When results show: see "Dorada 4.12.".
- **Grades:** `PolaganjeRepository` max/last/max-points queries count an online test only when `pregledan` ("Završi evidentiranje"), which for an
  online test needs state ZAVRSEN and manual points on every manual task (409 `Test još nije završen.` / `Upiši poene za ručne zadatke.`). Paper-only
  endpoints of `TestService` (PUT, ispitanici, evidentiranje) are 409 `Online test se menja kroz online tok.` for an online test; deleting it is 409
  while the entry is open or it runs (`Test je u toku; prvo ga završi.`); a finished test is deleted together with its primerci and polaganja (the
  front warns that the points leave the grade proposal too).
- **Computer login (phase 2):** `POST /public/nalog/racunar/zahtev` (ANONIMNO, 200 per hour per address, token 32 chars for the QR and a secret in the
  cookie `gfs_racunar`, both only as SHA-256 in `prijave_racunara`, valid 2 min, one minute more after approval), `GET .../zahtev` (polling; ODOBREN
  signs out this browser's old device and sets `gfs_student` with way RACUNAR in the same answer, once), `GET|POST /public/nalog/racunar/{token}[/odobri]`
  (STUDENT; only a device of way **KOD** approves, else 403 `Računar se odobrava sa telefona.`; expired 410 `Prijava je istekla. Osveži stranu na
  računaru.`). A RACUNAR session lasts `gfs.nalog.racunar-trajanje` (PT4H) from login and is never extended; `POST /public/nalog/prijava` with
  `racunar: true` makes one too; `GET /public/nalog/ja` carries `nacin`. `PristupMatrica.Pravilo` got an optional `osim` pattern so
  `/public/nalog/racunar/{token}` (STUDENT) excludes `/public/nalog/racunar/zahtev` (ANONIMNO). `CiscenjePrijave` deletes requests older than 1 day.
- **Computer = test only (9.12.2026, branch `fix/racunar-samo-test`):** a RACUNAR session may use only `PristupMatrica.racunar()` inside the account
  area (`/public/nalog/**`, `/public/lti/**`): `ja`, `odjava`, the login steps of `/r` (`stanje`, `kod`, `prijava`, `pomoc`), the computer flow
  `racunar/*`, `testovi[/{id}[/ulaz|zadaci/{z}|predaj|dogadjaj|rezultat]]` and `predmeti/{id}/testovi` (the "other tests today" card: allowed results
  only, no tasks or materials). Outside that area it keeps the ANONIMNO paths (`/public/mediji`, `/public/uzivo`, `/public/fajlovi`, `/public/upis`,
  `/public/ws`, `/auth/*`). Everything else, ADMIN too, is 403 `Na računaru je dostupan samo test.` from `RacunarSamoTestFilter` (right after
  `GfsAutentikacijaFilter`, matcher `PristupMatrica.racunarDozvoljeno()`; `StudentAutentikacija.racunar()` comes from the device's `nacin`). Fail
  closed: a new STUDENT endpoint is forbidden to RACUNAR until it is added to the list; `PristupMatricaTest.naRacunaruSamoTest` walks every mapping
  with a RACUNAR cookie and compares the allowed ones with `RACUNAR_SME_U_NALOGU`. `RezultatTestaStudenta.predmetId` (last field) lets the front read
  that card without `GET /predmeti`. Known limit: `/f/<kod>` (ANONIMNO, files by the code on the board) stays reachable from a computer, as it is
  from any browser without a session.
- **Migration V32 (additive, idempotent):** new tables `sabloni_testa`, `sablon_stavke`, `sablon_stavka_izvori`, `test_stavke`, `test_smene`,
  `test_izbor`, `test_primerci`, `test_primerak_zadaci`, `test_dogadjaji`, `test_ispravke`, `prijave_racunara`; columns `testovi.nacin` (default PAPIR),
  `sablon_id`, `rezim`, `trajanje_min`, `seme`, `objavljeno`, `objava_tacni`, and `grupe_zadataka.bodovanje` / `konacno_priznaje_korake`.
  **Rollback across V32:** an older image ignores the new tables and columns, but it cannot read a `studentski_uredjaji` row with `nacin = 'RACUNAR'`
  (unknown enum) and it would count unreviewed online tests in grades. First run
  `delete from studentski_uredjaji where nacin = 'RACUNAR'; delete from pokusaji where vrsta in ('RACUNAR_ZAHTEV', 'TEST_ULAZNI_KOD');`, and do not roll
  back while an online test exists that is not `pregledan` (or delete its `polaganja`).
- **Dorada 4.12. (spec section 24, plan section "Dorada 4.12."):** columns in V32: `testovi.samo_racunar` (default 1),
  `potvrda_identiteta` (1), `prikaz_poena` (`ODMAH` | `NA_OBJAVI`, enum `PrikazPoena`), `prikaz_netacnih` (1); the last three also on
  `sabloni_testa` (defaults of a new test); `test_primerci.identitet_potvrdjen`, `identitet_napomena`.
  - **Samo računar (24.2):** `PolaganjeOnlineTesta.proveriRacunar`: with `samoRacunar` entry, reading tasks, saving and submitting from a non-RACUNAR
    session are 403 `Test se radi na računaru u učionici.` (reading state after PREDATO/ZAVRSEN and the result are allowed from any session).
  - **Potvrda identiteta (24.3):** `PotvrdaIdentiteta` (one place): a primerak is confirmed when its own `identitet_potvrdjen` is set or, computed
    on demand (24.14.3), a non-cancelled primerak of the same student on another ONLINE test of the same `datum` with the same `aktivni_uredjaj_id`
    of way RACUNAR is. `OcenjivanjeOnlineTesta.upisiPolaganje` writes no `Polaganje` (and deletes an existing one) while unconfirmed.
    The inheritance query is plain JDBC, so whoever changes `aktivni_uredjaj_id` must flush before reading it (`ulaz` uses `saveAndFlush`;
    without it the answer to entering the second test said "not confirmed" until the next poll).
    `POST /test/{id}/online/primerci/{pid}/identitet` (`IdentitetCmd {potvrdjen, napomena}`, ADMIN): confirm needs an entered primerak (409 `Student još
    nije ušao u test.`), after the smena closed a napomena (400 `Potvrda posle završetka testa traži napomenu.`), not `pregledan` / not PONISTEN (409);
    withdrawing clears the linked primerci too (locked in id order); events `IDENTITET_POTVRDJEN` / `IDENTITET_POVUCEN`. `POST /test/{id}/online/racunar`
    (`RacunarCmd {studentId, broj, identitet}`, ADMIN) approves an open `prijave_racunara` request by its 4 digits (`PrijavaRacunaraService.odobriOdNastavnika`,
    404 `Nema računara sa tim brojem. Osveži stranu /r na računaru.`, 409 `Dva računara imaju isti broj. Osveži stranu /r na jednom.`), event
    `RACUNAR_OD_NASTAVNIKA`, and with `identitet` (default true) confirms at once. "Završi evidentiranje" is 409 `N predatih primeraka nema potvrđen
    identitet: potvrdi ih ili poništi.` (`OnlineTestPravila`). Console: `KonzolaTesta.potvrdaIdentiteta`, `cekajuPotvrdu`; `StudentKonzole` and
    `StudentRezultata.identitetPotvrdjen` (effective time).
  - **What the student sees (24.4):** `PATCH /test/{id}/online/podesavanja` (`PodesavanjaTestaCmd`, nulls ignored, ADMIN) changes the four settings any
    time; changing `potvrdaIdentiteta` re-writes the polaganja. `GET /public/nalog/testovi/{id}/rezultat` (`?pregled=1` only records the learning event
    `REZULTAT_TESTA`, see `docs/agenti/podaci-o-ucenju-dogadjaji.md`) is 404 until the primerak is PREDAT, confirmed and
    (`ODMAH` or published); before publish `privremeno`, `polozio` null, `cekaPregled` = max points of manual tasks without manual points; per-task points
    and fields only when `detaljiVidljivi` (published with `tacni`, or `prikazNetacnih` and (published or smena closed)); `tacno`/`resenjeSvgId` only with a
    publish with `tacni`. `PolaganjeStudenta` carries `potvrdaIdentiteta`, `identitetPotvrdjen`, `rezultatDostupan`, `sledeci`; the subject list adds an
    unpublished allowed result as `privremeno: true, racunaSe: false`.
  - **Two tests in a row (24.14):** `OnlineTestService.zavrsi` does not shorten the RACUNAR session of a student who still has a DODELJEN/U_TOKU primerak
    on another ONLINE test whose smena is not closed: of the same day, or of **any** day when its entry is open (22.12.2026: closing an old test
    logged out a student in the middle of another one); `PolaganjeStudenta.sledeci` (PREDATO only) is such a test with
    `ulazOtvoren`: first one the student already entered (U_TOKU, also from another device), then one with an open ulaz, then the rest,
    smallest id among equals (9.12.2026: a never-opened test with a smaller id used to hide the open one behind „Sledi: … Sačekaj“).
    `stanje` of a U_TOKU primerak from another device stays 409 `Test je otvoren na drugom uređaju.`; every new computer login is a new
    device, so the front offers „Nastavi na ovom računaru“ (`ulaz` with `preuzmi`, event PREUZEO) even when the first read is that 409.
- **One test at a time (22.12.2026, branch `feature/izbor-testa`, no migration):** a student is in at most one test, on any device.
  - `PolaganjeOnlineTesta.ulaz` locks all his unsubmitted primerci in open smene **in test-id order** (`OnlineTestService.zakljucajNepredate`; the same
    order in `vrati` and `identitet`, otherwise two parallel entries deadlock), then: another test already running for him -> 409 `Prvo predaj test
    „X“; dok on traje, drugi test ne može da počne.`; another waiting room (U_TOKU before "Pokreni") -> freed (`oslobodiCekaonicu`: DODELJEN,
    `usao` null, event `PRESAO`), so its time runs only from the next entry. `StanjeTesta.rok` is unchanged.
  - `ulaz` and `vrati` are READ_COMMITTED: the state is read after the locks.
  - `TestNaNalogu.pokrenut` (additive): "Pokreni" was pressed; with `faza` ULAZ it means the student can start right away. `StudentKonzole.biraTest`
    (additive): not entered, but signed in on a computer used in the last 11 min and in no test, so he is on the choice screen.
- **Tests:** `BodovanjeZadatkaTest`, `IzvlacenjeTestaTest` (pure), `OnlineTestDbTest` (flow to publish, JSON keys, two devices, expiry with
  tolerance, parallel double submit, key correction vs manual points, bank 409, computer login; dorada: samo računar, identity and result before
  publish with JSON keys, teacher computer login 404/409/success, two tests in a row and identity inheritance only on the same device and day; its
  `napravi()` uses the pre-dorada settings so older cases stay as they were), `PristupMatricaKlasaTest` and the snapshot.
