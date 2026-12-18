# GFSSystem

Academic management system for Gradjevinski Fakultet Subotica (GFS).

## Tech Stack

- **Java 21** with **Spring Boot 4.1.1**
- **Jackson 3** (Boot 4 default) with `spring.jackson.use-jackson2-defaults=true`: keeps the Boot 3 / Jackson 2 JSON
  behavior the frontend and tests rely on (null into a primitive field gives 0, trailing text after the JSON is ignored,
  Jackson 2 property order). Without it a body like `{"x": null}` for an `int` would be a 400 instead of 0.
- **Spring Data JPA** with **MySQL** database, schema owned by **Flyway**
- **Lombok** for boilerplate reduction
- **MapStruct** and **ModelMapper** for DTO mapping
- **Spring Validation** for input validation
- **Spring AOP** for cross-cutting concerns
- **Spring AI 2.0.1** MCP server (`spring-ai-starter-mcp-server-webmvc`, MCP SDK 2.0.0, stateless) for Claude, see "MCP za Claude-a";
  **ArchUnit 1.5.1** (tests) guards its access boundary

## Project Structure

```
src/main/java/tri/novica/gfssystem/
├── advice/          # Exception handlers (ApiExceptionHandler)
├── config/          # Configuration (JacksonConfigs, uživo WebSocket/STOMP and scheduling)
├── dto/             # Data Transfer Objects
│   ├── aktivnost/   # Activity DTOs
│   ├── domaci/      # Homework DTOs
│   ├── grupa/       # Group DTOs
│   ├── ocenjivanje/ # Grading DTOs
│   ├── onboarding/  # Student onboarding DTOs (sessions, submissions, public form)
│   ├── predavanje/  # Lecture DTOs
│   ├── predmet/     # Subject DTOs
│   ├── student/     # Student DTOs (includes pregled/ subdirectory)
│   └── test/        # Test/Exam DTOs (includes tip/ subdirectory)
├── entity/          # JPA Entities
│   ├── converter/   # JPA converters
│   └── view/        # Database views
├── exceptions/      # Custom exceptions
├── mcp/             # MCP server for Claude: core (key filter, errors, patch, budget), alati/ (tools), servis/ (facades), rest/ (upload)
├── repository/      # Spring Data repositories
├── rest/            # REST controllers
├── security/        # Spring Security (SecurityConfig: MCP chain + main chain), PristupMatrica, sessions, CORS
├── service/         # Business logic services
├── utility/         # Utility classes (Mapper, Sorting)
└── validation/      # Custom validators
```

## Domain Entities

- **Predmet** - Subject/Course
- **Grupa** - Student group
- **Student** - Student
- **Predavanje** - Lecture
- **Aktivnost** - Student activity during lecture
- **Domaci** - Homework assignment
- **UradjenDomaci** - Completed homework
- **Test** - Exam/Test
- **TipTesta** - Test type
- **Polaganje** - Test attempt/result
- **TestGrupa** - Test group association
- **OnboardingSesija** - Onboarding session of a group (`onboarding_sesije`): public token, active flag, expiry, max submissions
- **Prijava** - A student's submission in a session (`prijave`), status `StatusPrijave` (`NA_CEKANJU`, `PRIHVACENA`, `ODBIJENA`)
- **Anketa**, **AnketaGlas**, **AnketaSablon**, **AnketaFolder** - Quick class poll, one vote per student, saved questions and their folders (see "Brza anketa")

## Manual "older student" flag (`Student.stariji`)

A teacher-only label for students who changed programme and count as part of a younger group (`V23`). It is set through `PUT /studenti/{id}`
(`UpdateStudentCmd.stariji`, `Boolean`: null leaves it as it is) and read by the teacher DTOs: `StudentInfo`, `StudentListItem`, `GrupaStudentInfo`,
`PredavanjeStudentInfo`, `DomaciStudentiInfo` (the homework view has no such column, so `DomaciService.getDomaci` fills it with one
`StudentRepository.stariji` query), `StudentPregledDetails`, and in Uživo `UcesnikStanje`, `UcesnikZadatka`, `RangTacnostiStavka` (one
`UcesnikRepository.findStariji` query per snapshot; typed-name guests have no student, so no flag).
- **It changes nothing else:** group, points, grade proposals, access, and the older counters `brojStarijihPrisutnih`, `brojStarijih`, `starijiOdGrupe`,
  which still mean "outside the group, from an older generation".
- **Students never see it:** `JavnaRangTacnostiStavka` has no such field, `RangTacnostiService.zaProjektor` passes `false`, and no phone, account or `/public/**` DTO
  carries it. Any new DTO under `/public/**` must keep it out.

## Onboarding

A teacher opens a session for a group (`POST /grupe/{id}/onboarding`, link/QR with a 32-char token), students submit
the public form, the teacher accepts or rejects (`OnboardingRest`, `/onboarding/{id}/...`; accepting creates the
`Student` in the session's group). Logic lives in `OnboardingService`, field rules in `validation/PrijavaPP`.
- **Public API is only `/public/upis/{token}`** (`PublicUpisRest`: `GET` info, `POST` submit; 404 unknown token,
  410 closed, 406 for an unacceptable `Accept` before the service runs). It has no auth: the frontend nginx serves it
  as `/api/public/upis/...`, and the only API prefix the host nginx exempts from basic-auth is `/api/public/` (its
  public-path regex also exempts the SPA route `/upis/`, assets and hashed bundles, none of which reach the backend).
  Any new mapping under `/public/**` is therefore unauthenticated on the internet automatically: put only
  student-facing endpoints there.
- **WhatsApp group link:** `grupe.wa_link` (Flyway `V9`), set by the teacher with `PATCH /grupe/{id}/wa-link`
  (`{"waLink": "<link>"|null}`, key required and unknown fields 400 like `PragProlazaCmd`; null/blank removes it). `utility/WaLink`
  accepts what WhatsApp shares (with or without scheme, `www.`, `invite/`, a query) and stores only
  `https://chat.whatsapp.com/<10-40 alnum>`; anything else is 400, because the link is shown on the public form. The public
  `POST /public/upis/{token}` returns it in `PodnetaPrijavaInfo.waLink` (after a successful submit only, never in `GET`), and
  `GrupaPregledInfo.waLink` carries it to the group page.
- **Contacts for the phone:** `GET /grupe/{id}/kontakti.vcf` (behind basic-auth, never under `/public`): one vCard 3.0 file
  (`utility/VCard`, UTF-8, CRLF, RFC 2426 escaping) with every student of the group that has a phone or an email, ordered by
  index; numbers normalized to `+381...` (`utility/Telefon`), the group name as the name suffix and `CATEGORIES`
  ("Ana Petrović GD-2026"), `Content-Disposition: attachment` with an ASCII file name, `Cache-Control: no-store`.
- **Only new students:** dedupe by (canonical index, enrollment year) against `studenti`, against pending submissions in
  the same session, on edit and on accept. `IndeksUtil.kanonski` strips whitespace, upper-cases, drops a `/YYYY` suffix equal to the
  year and leading zeros of the number (`"gd 01/2026"` + 2026 -> `GD1`); `POST /studenti` and `PUT /studenti/{id}` store the same form.
  The public form sends `GD` + number and the year separately; the year is proposed from the session's group but the student may change
  it (2000 to current school year + 1, `PrijavaPP.maxGodina`): the accepted student goes into the **session's group** with **their own**
  `godina` (a student who enrolled earlier keeps their real generation, so the index pair stays unique).
- **Phone numbers are E.164** (`utility/Telefon.uE164`): `+...` kept, `00...` -> `+...`, a leading `0` -> `+381` (Serbia), `381` + 8-10 digits
  -> `+381...`; spaces, dashes, dots, slashes and parentheses ignored; anything else is 400 `Broj telefona nije ispravan. ...`. Applied by
  `PrijavaPP` (public form and the teacher's edit of a submission) and `StudentService` (manual add/edit; an unchanged legacy value is kept
  so an old record can still be edited). The vCard export still goes through `Telefon.uMedjunarodni`, which passes E.164 through. V16
  normalizes only the unambiguous stored forms (see "Database").
- **Concurrency:** every change to a session (submit, accept, reject, accept-all, edit, `PATCH`) first locks the session
  row (`findByTokenForUpdate` / `findByIdForUpdate`, `PESSIMISTIC_WRITE`) inside the same `@Transactional` method.
- **Time** comes from the `Clock` bean in `GfsSystemApplication`; use `LocalDateTime.now(clock)`, tests use `Clock.fixed`.
- **Errors never leak:** `ApiExceptionHandler` maps unreadable JSON to 400 "Neispravan format podataka.", a bad path
  parameter to 400, Spring's own 404/405/415 to their status, and anything unexpected to 500 "Sistemska greška." (the
  exception text goes only to the log). The client IP for the log is the first `X-Forwarded-For` element (log only).
- Tests: `OnboardingServiceTest` (Mockito) and `rest/PublicUpisRestTest` (`@WebMvcTest`, mocked service) run without a DB.

## Uživo (live interactive presentation)

Kahoot-like lecture: the teacher builds a presentation (INFO and question slides), starts a run (`izvodjenje`, 6-digit
code), students join from their phones and answer live. Code lives in `entity/uzivo`, `repository/uzivo`, `service/uzivo`,
`rest/uzivo`, `dto/uzivo` and the WebSocket part in `config/`; schema in Flyway `V7__uzivo.sql` (idempotent; originally V5, renumbered after the redesign's V6).
- **Teacher REST** (outside `/public`, behind basic-auth on staging/prod): `/prezentacije`, `/slajdovi`, `/mediji`,
  `/izvodjenja` (commands `POST /izvodjenja/{id}/komande`, moderation, results).
- **Runs of a lecture:** `GET /izvodjenja` takes three optional filters, `prezentacijaId`, `status` and `predavanjeId` (runs bound to that lecture;
  newest first, same `IzvodjenjeInfo` rows). The lecture screen lists "Prezentacije na ovom predavanju" with it. `PredavanjeDetails.predmet` carries
  `{id, naziv}` (the front picks the subject's presentations by that id).
- `NastavnickoStanje.pocetakMs` (epoch ms, zona `Clock`-a) je osnova štoperice u konzoli i daljinskom; vremena u stanju su uvek epoch ms.
- **PLATNO slide (slide builder, phase 1; `V8__platno.sql`):** `TipSlajda.PLATNO` holds a canvas document in `slajdovi.platno`
  (JSON, <= 1 MB): `dto/uzivo/platno/*` (records `Platno`, `Sloj` = TEKST|SLIKA|OBLIK|TABELA|FORMULA|CRTEZ, `Animacija`, ...).
  `service/uzivo/PlatnoJson` is the strict parser (unknown field, wrong subtype, trailing tokens or a string instead of a number
  or a number/boolean/ordinal where a string/enum is expected = 400; floats are NOT accepted as ints; `izKolone` reading the stored column is lenient about unknown fields so a rolled-back image still reads newer data). `validation/PlatnoPP.normalizuj` fills defaults and rounds numbers to 2 decimals, then
  `proveri` enforces limits (300 layers, animation targets must exist, font from the catalog
  `PlatnoPP.FONTOVI`); called from `SlajdPP` / `PrezentacijaService`; existence of every `medijId` (background, image, drawing, formula `slikaIzvora`) is checked by `PrezentacijaService`, not by `PlatnoPP.proveri` (which only collects them in `medijIds`). `SlajdCmd.platno` / `SlajdDetails.platno`: a `PUT` of a PLATNO slide must send `platno` back
  (a `PUT` without it is 400, the server does not keep the old one; an old-flow command on an INFO slide clears it). `SlajdMapper.uDetailsZaIzvodjenje`
  gives the run snapshot without the drawing strokes (`potezi`). Notes limit is 20 000 chars.
- **Drawing strokes for the projector** (phase 5): `GET /slajdovi/{id}/potezi` (`SlajdRest`, behind basic-auth, never under
  `/public/**`) returns `PoteziSloja{slojId, medijId, sirina, visina, potezi}` for every CRTEZ layer in layer order (empty
  list for INFO, PITANJE and PLATNO without drawings; 404 `Slajd nije pronađen.`). Read-only, takes no lock
  (`PrezentacijaService.poteziSlajda`). It exists because `SlajdMapper.uDetailsZaIzvodjenje` strips `potezi` from the run
  snapshot (up to 4 snapshots/s with the current and next slide, a drawing may have 20 000 points), so the audience window
  and the console fetch strokes once per slide; `sirina`/`visina` is the layer size the points belong to (the front scales
  them to the size in the snapshot). The snapshot stays without strokes.
- **Slide transition** (phase 5; `V10__prelaz_slajda.sql`, the plan said V9 but V9 was already `grupe.wa_link`):
  `Slajd.prelaz` is an `@Embedded PrelazSlajda` (nullable columns `slajdovi.prelaz_efekat`, `prelaz_smer`, `prelaz_ms`;
  all null = no transition, Hibernate then returns null) and belongs to the slide, not to the canvas document, so it works
  for every slide type (INFO, PITANJE, PLATNO). DTO `Prelaz(TipPrelaza efekat, SmerPrelaza smer, Integer trajanjeMs)` is
  the last component of `SlajdCmd` and `SlajdDetails` (and so of `NastavnickoStanje.trenutniSlajd`/`sledeciSlajd`);
  `null` = no transition. `TipPrelaza` FADE|GURANJE|BRISANJE, `SmerPrelaza` LEVO|DESNO|GORE|DOLE (the side the new slide
  comes from). `SlajdPP.normalizuj(Prelaz)`: no `efekat` -> whole transition null; FADE -> `smer` null; GURANJE/BRISANJE
  without `smer` -> DESNO; no `trajanjeMs` -> 500. `SlajdPP.proveri`: `trajanjeMs` outside 100..5000 -> 400
  `Trajanje prelaza mora biti od 0,1 do 5 sekundi.` (checked before the type branches, also for PLATNO). Duplicating a
  slide or a presentation copies it, import keeps it. A `PUT` without `prelaz` clears it (full replacement, like
  `platno`), so the old frontend, which does not send it, removes a transition on save (it also never shows one). The
  server only stores it; the frontend plays it (audience window only, one slide forward).
- **Order of presentations (vežba number, V21; spec `docs/superpowers/specs/2026-10-29-redosled-prezentacija-design.md` in the wrapper repo):**
  `Prezentacija.vezba` (Integer 0-99, `null` = no number; `utility/Vezba`: bounds, 400 `Broj vežbe mora biti od 0 do 99.`, `izNaziva` = first number
  after a leading `Vežbe`/`Vezbe`, the same rule as the V21 fill). Set on `POST /prezentacije` (`CreatePrezentacijaCmd.vezba`, strict integer) and
  changed only by `PATCH /prezentacije/{id}/vezba` (`VezbaCmd`, strict like `PragProlazaCmd`; locks only the presentation row, does not touch
  `izmenjeno`); `PUT` of a presentation ignores it, duplicating copies it, MCP `napravi_prezentaciju` takes an optional `vezba` and otherwise derives it
  from the name. The kind `VrstaPrezentacije` (`GRADIVO` = no question, `PITANJA` = questions but no ZADATAK slide, `ZADACI` = at least one ZADATAK
  slide) is **never stored**: `PrezentacijaInfo`/`Details` compute it with `brojZadataka`, plus `kreirano`, `poslednjePustanje` (latest run start) and `brojFajlova` (last field: files of the presentation,
  whole and per slide; lists and `izbor` count them with one aggregate query, `FajlPrezentacijeRepository.brojPoPrezentaciji`).
  `GET /prezentacije/izbor?predmetId&grupaId&posle` (ADMIN, readOnly; `predmetId` required) returns `IzborPrezentacija {stavke, predlog}`: every
  presentation of the subject in the order of `RedosledPrezentacija.REDOSLED` (vežba ascending, no number last; within a vežba gradivo, pitanja, zadaci;
  then name and id; the front's `porediPoVezbi` mirrors it), each with `pustenoGrupi` (latest run of that group, any status); `predlog` (at most 3 ids) is
  `RedosledPrezentacija.zaGrupu` with a group (owed ZADACI of vežbe below the furthest vežba the group has run, then every unplayed numbered presentation
  from that vežba on; older unplayed gradivo is not suggested; presentations without a number and ones in progress never) and `posle(posleId)` without one
  (the next ones in order). A run counts as played for the group whatever its length or status.
- **Formulas are not interpreted on the server:** the round snapshot (`PitanjeSnimak.od`) copies question and option
  texts with `$...$` (and `\$`) verbatim, also through the JSON round trip (`PitanjeSnimakTest.snimakCuvaFormuleDoslovno`);
  there is no LaTeX check on the server, the front renders them.
- **Import of many slides** (PowerPoint import, phase 2): `POST /prezentacije/{id}/slajdovi/uvoz` (`UvozSlajdovaCmd{posle, slajdovi}`, 1-200 slides, every slide validated before the lock, error `Slajd N: ...`, one transaction, 201 with the whole `PrezentacijaDetails`). `config/UvozConfig` answers 413 for `Content-Length` > 10 MB on that path (Spring/Tomcat have no JSON body limit; chunked requests are stopped by the frontend nginx `client_max_body_size 11m`). `FormatBroja.ARAPSKI` = `1 2 3` without punctuation (`arabicPlain`).
- **Steps:** `TokIzvodjenja.brojKoraka` = gradual INFO list items, or for PLATNO the number of animations with trigger KLIK;
  `NastavnickoStanje.brojStavki` is that step count (name kept for the old frontend). If an edit during a run lowers the
  count, the step is clamped and the phase stays null (no 500).
- **Theme:** `prezentacije.tema` (`Tema` NACRT|BELA|PAPIR|TAMNA|PONOC|FAKULTET, default NACRT) is carried in the states (`tema`).
- **Public entry points, exactly these three:** `/public/uzivo/**` (`PublicUzivoRest`: info, `ja`, join with the
  `gfs_uzivo` cookie, HttpOnly, 32-char token, only its SHA-256 in the DB), `/public/mediji/{uuid}` (slide images) and the
  student WebSocket `/public/ws`. Nothing else uzivo-related may go under `/public/**` (nginx exempts `/api/public/` from auth).
- **WebSocket (STOMP, plain WS, no SockJS)**, `WebSocketConfig`: `/ws` teacher, `/public/ws` student; allowed origins =
  `gfs.front.url` (same list as REST CORS); message size 8 KB, heartbeat 10 s / 10 s, simple broker `/topic` + `/queue`,
  app prefix `/app`, user prefix `/user`. The role is bound to the endpoint, never derived from the path text: `/ws` is
  registered with `UzivoHandshakeInterceptor.nastavnik()`, `/public/ws` with `.student(...)`, which needs a valid cookie
  (participant exists, not kicked, run AKTIVNO), otherwise HTTP 403; principal `u-<ucesnikId>` / `n-<uuid>`
  (`UzivoHandshakeHandler`).
- **Authorization** (`UzivoChannelInterceptor`, exact regexes, never `startsWith`): a student (run X) may SUBSCRIBE only
  `/topic/izvodjenja/X/javno`, `/user/queue/licno`, `/user/queue/greske`, `/app/izvodjenja/X/pocetno` and SEND only
  `/app/izvodjenja/X/odgovor`; a teacher may SUBSCRIBE `/topic/izvodjenja/{id}/nastavnik|javno` and
  `/app/izvodjenja/{id}/nastavnik-pocetno` and SEND nothing. Anything else -> ERROR frame and the connection closes.
  Every student frame (CONNECT, SUBSCRIBE, UNSUBSCRIBE, SEND, heartbeat, client DISCONNECT) takes a token from one
  bucket per participant, shared by all their sessions (burst 15, 5/s). Over the limit, SEND and heartbeats are dropped
  silently (as are SENDs of kicked participants, `IzbaceniRegistar`), while CONNECT/SUBSCRIBE/UNSUBSCRIBE get an ERROR
  frame and the connection closes, so the client reconnects instead of sitting without its initial state. DISCONNECT is
  never dropped and never refills; Spring's synthetic DISCONNECT at the end of a connection (no `simpHeartbeat` header)
  is free, so a reconnect costs 5 tokens. A bucket is removed only when full. Do not enable `setPreserveReceiveOrder`:
  Spring then only logs interceptor exceptions (no ERROR frame, connection stays open).
- **Student caps** (same interceptor, tracked from CONNECT until `SessionDisconnectEvent`): per session each destination
  (and each subscription id) at most once and at most 6 subscriptions (the four allowed destinations fit; a duplicate is
  an ERROR); per participant at most 3 active sessions (tabs/phones; a 4th CONNECT gets ERROR `Previše otvorenih veza.`,
  a stale session frees its slot once the server notices the dead socket via heartbeat). Inbound frames run on a pool,
  so a `SessionDisconnectEvent` can arrive before that session's CONNECT/SUBSCRIBE: ended session ids are remembered for
  5 minutes, late frames of an ended session are rejected and reserve nothing, and `pocisti()` (every 60 s) drops any
  slot or subscription still held by an ended session.
- **Lock order (invariant):** presentation row -> izvodjenje row(s) -> slides/rounds. `PrezentacijaService` locks the
  presentation and, through `PrezentacijaPromene.zakljucaj` (implemented by `UzivoPrezentacijaPromene` ->
  `IzvodjenjeService.zakljucajAktivna`), the active runs in ascending id **before** any slide write, so a slide edit
  and a teacher command (which locks only the run) never take the two rows in opposite order. `IzvodjenjeService.obrisi`
  also locks the presentation first. Anything new that touches both must follow the same order.
- **Runs without saving** (`cuvanje=false`): `ZAVRSI` (and the 12 h auto-end) deletes the run's answers, rounds and
  participants; only the `izvodjenja` row stays (no results view). With saving nothing is deleted.
- **Media**: files under `gfs.mediji.dir` (env `GFS_MEDIJI_DIR`; in the container a volume), metadata in `mediji`. The
  default `${java.io.tmpdir}/gfs-mediji` only suits dev; `MedijService` logs a WARN at startup when it is in use.
  `mediji.vrsta` (`VrstaMedija` `SLIKA` | `PRILOG_SLIKA` | `PRILOG_PDF` | `RENDER_SVG`, V11, default `SLIKA`, `varchar(20)` so a new kind needs no
  migration) tells slide images from the bank's attachments and rendered SVGs: the public `GET /public/mediji/{uuid}` serves only `SLIKA` and
  `RENDER_SVG` and answers 404 for anything else (see "Banka zadataka"); slide and question images (`slikaId`) and PLATNO layers accept only
  `SLIKA` (400 `Medij nije slika.` otherwise, checked before the lock with one query for the PLATNO ids), so a re-render never deletes a file a slide uses.
  `MedijService.obrisi` inside a transaction deletes the file only **after commit** (a failed commit keeps row and file together), and the file of
  a medium saved in a transaction that rolls back is deleted (no orphan files); outside a transaction both happen at once.
- **"Ni ranije"** (`StanjeService`): phones get `JavnoStanje`; the projector renders `NastavnickoStanje.javniRezultat`
  and `javnaRangLista`, built by the same methods. The only difference: phones get option texts in the result only when
  text is allowed (PITANJE mode or Detalji); the projector always has them.
- **Question results** (`RezultatBuilder`, pure; `tacanPrikazan` = teacher always, public only after `TACAN` on a closed question):
  `Rezultat.tacnih` (last field) = correct answers among `ukupno` (one correct option; for VISE_TACNIH exactly the set of correct
  options; BROJ within `Ocenjivac.uOdstupanju`; KRATAK_TEKST among the normalized accepted answers), `null` for ANKETA, SKALA, an
  estimate, open KRATAK_TEKST or while correctness is hidden; in the public result it counts only the answers that result shows
  (hidden text groups excluded). BROJ (`RezultatBrojevi.vrednosti`) lists **every** distinct value (no median since 2026-10-28, no
  top-10 cap: at most one per participant, like the text groups; exact double equality, `-0` = `0`), most frequent first, then by
  value, each `BrojStavka.tacan` (`null` while hidden or for an estimate). The order never depends on correctness, so it leaks nothing
  before `TACAN`. `RezultatTekst.tacan` as before. Tests: `RezultatBuilderTest`, `JavnoStanjeTest` (`brojTacnostVrednostiIBrojTacnihTekPosleTacan`,
  `opcijeBrojTacnihTekPosleTacan` and the all-states matrix: no `tacan`/`tacnih` before `TACAN`).
- **Publishing** (`UzivoObjavljivac`): event listeners run after commit on the request/STOMP thread and only mark the
  run dirty (never read the DB or wait for a lock there). Reading and sending happen on the publisher thread under a
  per-run lock, one `StanjeService.snimci` read per run: a command, timer, moderation or kick (`IzvodjenjePromenjeno`,
  `UcesnikIzbacen`) triggers it at once on `taskScheduler`; joins (`UcesnikPrijavljen`), answers and connect/disconnect
  wait for the 250 ms `flush` (teacher topic at most 4x/s, a 300-join burst is one read per flush). Personal state does
  not bump `verzija`. `UzivoSchedulingConfig.taskScheduler` has 4 threads (flush, immediate publishing, deadlines,
  maintenance).
- Tests: `config/UzivoChannelInterceptorTest`, `service/uzivo/UzivoObjavljivacTest` (no Spring) and `UzivoWebSocketIT`
  (real STOMP client against `RANDOM_PORT` and MySQL; commits and cleans up its own data). The uživo `*DbTest` classes
  (`IzvodjenjeServiceDbTest`, `PrezentacijaServiceDbTest`, `UcesnikOdgovorDbTest`: locking, cascades, constraints) and the
  IT need a real MySQL (`SPRING_DATASOURCE_URL`, e.g. `jdbc:mysql://localhost:3307/gftest` on novica-dev (throwaway `gfs-redizajn-mysql`, never `shared-mysql`)); the rest are
  plain unit tests.

### Zadatak slide (banka phase 2, project B)

Slide type `ZADATAK` (spec `docs/superpowers/specs/2026-10-18-mcp-nastava-design.md` 11 and banka spec 4 in the wrapper repo): every
phone gets its own random variant from a node of the subject's PREDAVANJE bank, the student types the answers per field of the
group's schema, the console and projector show results per variant and, on `Shift+R` (`RESENJE`), the solution.
- **Slide:** `slajdovi.grupa_zadataka_id` (FK `ON DELETE SET NULL`), `zadatak_vreme_sekunde` (5-600 or null), `zadatak_broj_varijanti`
  (1-50 or null = all active). `SlajdCmd.zadatak` / `SlajdDetails.zadatak` (`ZadatakSlajdaInfo`: path, leaf or not, candidates, schema
  for a leaf, exclusions, warnings, built by `ZadaciSlajdova` in one batch per request). The group must be of the same subject,
  purpose PREDAVANJE (400 otherwise); a deleted group leaves the slide without one (warning, 409 on opening).
  `ZadatakSlajdaInfo.primerSvgId` (last component) is the text SVG of one candidate for the editor's example: the lowest variant id in
  the first leaf (tree order) that has a candidate of the slide's level (`StabloPredavanja.primer`, from `min(v.id)` of the same
  aggregate query, plus one batch query `svgTeksta` for all slides). It reaches only teacher views (editor, console state); MCP
  (`McpZadatakSazetak`) leaves it out and no phone or projector projection carries it.
- **Candidates and drawing** (`service/banka/KandidatiZadatka`, `service/uzivo/IzborVarijanti`): AKTIVNE variants with a render SVG in the
  leaves under the node, excluded subtrees (`iskljucene_teme`) skipped with a warning; `min(N, candidates)` drawn alternately per leaf.
  Randomness only from the `java.util.Random` bean (tests: `SeedRandom`).
- **Round snapshot** is a union (`SnimakRunde` = `PitanjeSnimak` | `ZadatakSnimak`, JSON `vrsta`; an old snapshot without `vrsta` is
  PITANJE). `ZadatakSnimak` holds only the drawn variants with their schema, correct answers and SVG ids at opening time: grading,
  results and the overview always follow the snapshot, never the current bank. A round whose snapshot does not match the slide type
  (`TokIzvodjenja.odgovaraSlajdu`) is treated as no round.
- **Assignment** (`ZadatakDodelaService`, table `zadatak_dodele`, `UNIQUE(runda_id, ucesnik_id)`, FK to `varijante` RESTRICT): always
  under the locked run row (open, reopen, `PONOVI`, participant join): an empty round deals evenly, a late participant gets a
  least-assigned variant. Opening locks the node's candidates after the run row (`VarijantaRepository.zakljucajKandidate`, ascending
  ids) and draws only those still AKTIVNE, so a variant deleted while the round opens never enters the snapshot (lock order run ->
  variants; deletion takes group -> variants and never the run, so no cycle).
- **Variant level (`nivo`, V15; spec `docs/superpowers/specs/2026-10-21-nivo-varijante-design.md` in the wrapper repo):** `Varijanta.nivo`
  1-3 (`utility/Nivo`: bounds, default 2, 400 `Nivo mora biti od 1 do 3.`) says how hard a variant is inside its type; it is not the group's
  `tezina` 1-5 ("Težina tipa"). REST: `VarijantaCmd.nivo` on `POST` (absent = 2), **ignored on `PUT`** (an old front must not reset it),
  `PATCH /banka/varijante/{id}/nivo` (`NivoCmd`, strict like `PragProlazaCmd`; no render, no status change, also on approved variants),
  `nivo` in `VarijantaInfo`/`VarijantaDetails`/`BankaPretragaStavka`, filter and sort field `nivo` in `GET /banka/pretraga`; copies (duplicate, Claude's
  copy, `KopijaGrupeService`) keep it. Slide `ZadatakSlajda.nivo` (`slajdovi.zadatak_nivo`, null = all levels); `ZadatakSlajdaInfo.brojAktivnihVarijanti`
  counts the slide's level and `brojAktivnihPoNivou` holds exactly three counts (levels 1, 2, 3) so the console can show the count for its own choice;
  warning `Nema aktivnih varijanti nivoa ★★★; odobri nacrte ili izaberi drugi nivo.`. Drawing (`KandidatiZadatka.kandidati(id, nivo)`) keeps only that
  level (counts come from one aggregate query grouped by group and level, `VarijantaRepository.aktivneSaSvgPoGrupiINivou`), so **every student of a round gets the same level**; none is 409
  `Grupa nema aktivnih varijanti nivoa ★★★.`. The round snapshot carries `nivo` (`ZadatakSnimak`, `VarijantaSnimak`), and so do `NastavnickiZadatak`
  (`izmenaNivoa`, `nivoZaOtvaranje`), `VarijantaRunde` and `PregledZadatka` (`nivo`, `nivoi`); phones (`JavnoStanje`, `LicnoStanje`, `PocetnoStanje`) and
  the projector's `javniRezultat` never do (`ZadatakStanjeTest.nivoVidiSamoKonzola`). MCP: `napravi_varijantu` requires `nivo` (facade, 400
  `Nivo je obavezan (1 do 3).` before the budget); a level-only `izmeni_varijantu` changes Claude's own unapproved draft in place and is 409
  `Nivo odobrene ili Novicine varijante menja Novica u banci.` on any other variant (never a copy, no budget); `pretraga_banke` filters by `nivo`.
- **Commands:** `NIVO` (only on a ZADATAK slide in CEKA, `Izvodjenje.zadatakNivo`: `null` = as on the slide, `0` = all levels, `1..3`; 409 `Nivo se menja
  pre otvaranja.` after opening; holds for the next opening and `PONOVI`, cleared on slide change, `TokIzvodjenja.nivo`), `BROJ_VARIJANTI` (only on a ZADATAK slide in CEKA; `null` = as on the slide, `0` = all, `1..50`; cleared on slide
  change) and `RESENJE` (toggle; on needs a closed round and at least one variant with a solution). `TACAN` on a paper-only task
  (no fields) is 409.
- **Answers** (`OdgovorService` + `OcenaZadatka`): STOMP `polja` (`kljuc -> string` for BROJ/TEKST, list of option ids for
  JEDAN_TACAN/VISE_TACNIH); the variant comes from the assignment, never from the message; each field graded by `OcenaPolja`
  against the snapshot, the task is correct when all fields are. Stored in `odgovori.polja` (JSON `kljuc -> {vrednost, tacno}`) and
  `odgovori.varijanta_id`.
- **"Ni ranije" for the task** (`StanjeService`, `ZadatakRezultatBuilder`): phones (`JavnoStanje.zadatak` = `JavniZadatak`,
  `LicnoStanje.zadatak` = `LicniZadatak`, `PocetnoStanje`) never get another participant's variant, a solution SVG id before
  `RESENJE` on a closed round, or correct values before `TACAN` on a closed round; the public state carries no variant content at
  all. The projector (`NastavnickiZadatak.javniRezultat`) follows three independent switches (results, TACAN, RESENJE). The teacher
  API (`/izvodjenja/{id}/stanje`, `/rezultati`, teacher STOMP) carries everything, so on prod the task is only safe while the teacher
  API is protected (see the wrapper README). Overview: `RezultatPitanja.zadatak` (`PregledZadatka`, `slajdId` from the snapshot);
  each `UcesnikZadatka` carries `polja` (`kljuc -> tacno`) and `uneto` (`kljuc -> text` as entered, schema order, built by the pure
  `UnetoZadatka` from the snapshot: BROJ as typed plus the field's unit, TEKST as typed, options by their text joined with `, `,
  an option missing from the snapshot as `#id`). `uneto` exists only in the teacher overview (`GET /izvodjenja/{id}/rezultati`),
  never in a phone projection or `javniRezultat` (`ZadatakStanjeTest.unetoNosiSamoPregled`).
- **Student identity seam:** `security/IdentitetStudenta` (`studentId(request)`, `dostupno()`); `NemaIdentiteta` is the bean only when no
  other exists (`IdentitetAutoKonfig`, `@ConditionalOnMissingBean`). Without the login project a scored run (`PokreniCmd.boduje`) is 409
  `Prijava studenata još nije dostupna.`; on branch `feature/prijava` the seam is live: `NalogIdentitet` (see "Prijava") replaces
  `NemaIdentiteta`, so a scored run starts and its join takes the student from `gfs_student` (403 `Potrebna je prijava studenta.`
  without one).
- **Not done yet (BE-8):** activities in a scored run (attendance and solved tasks written to the lecture) are not implemented, also
  not with the login: a scored run takes the student but records nothing on the lecture yet. When it is added, manual activity
  edits in `PredavanjeService` must lock the lecture row first (plan task BE-8). **That locking is already in place** since the
  check-in work (see "Čekiranje"): every manual activity change locks the lecture row (`PredavanjeRepository.findByIdForUpdate`).
  BE-8 must write an activity only for a student with a **current check-in** on the lecture: removing attendance deletes the check-in
  but keeps the student's participant row in a running scored run (security review 2026-10-28).
- Tests: `ZadatakRundaDbTest` (drawing, assignment, commands, deletion during opening), `ZadatakOdgovorDbTest` (answers, snapshot
  grading, SVG survival, overview), `OcenaZadatkaTest`, `UnetoZadatkaTest`, `ZadatakRezultatBuilderTest`, `ZadatakStanjeTest` (JSON of every phone
  projection per phase has no secret), `KandidatiZadatkaDbTest`, `PrezentacijaZadatakDbTest`, `ZadatakDodelaDbTest`.

### Partial credit (udeo, V30)

Only `VISE_TACNIH` is partial: `udeo = max(0, (correct chosen - wrong chosen) / number of correct)`; every other type 1 or 0 (`Ocenjivac.udeo`,
`udeoIzbora`, `tacnoIzUdela`); a ZADATAK stays all-or-nothing. `tacno` = `udeo >= 1`. Competition points = `round(base x udeo)`
(`Ocenjivac.poeni(Double udeo, ...)`). Columns `odgovori.udeo` (nullable DOUBLE, written by `OdgovorService`) and `preocene_odgovora.staro_udeo`.
- **V30 backfill:** for a `VISE_TACNIH` round (valid JSON snapshot, `vrsta` PITANJE or none) `udeo` is recomputed by the formula **only where the stored
  `tacno` equals the snapshot's exact-set grade** (the answer was never re-graded to the other value); a re-graded answer, every other type and a
  ZADATAK get `IF(tacno, 1, 0)`, no `tacno` stays NULL. Points change only in a competition and only for rows whose exact-set grade was 0 (they had 0
  points; now `round(base x udeo)`, base from the round's final `trajanje_ms`); a fully correct answer keeps its stored points. The trail gets
  `staro_udeo`/`stari_poeni` by the same rule from `staro_tacno`. A second run is a no-op (only `udeo IS NULL` rows). No temporary tables or views
  (CTEs inside the `UPDATE`s), so the migration needs no privilege beyond the earlier ones (`PopunaUdelaIT` passed as a user without `CREATE
  TEMPORARY TABLES`).
- **Rollback across V30:** additive, the old image starts; but its re-grade changes `tacno`/`poeni` and not `udeo` (and writes trail rows with
  `staro_udeo` NULL), and readers prefer `udeo`. Before going forward again: `UPDATE odgovori SET udeo = IF(tacno, 1, 0) WHERE tacno IS NOT NULL AND
  udeo IS NOT NULL AND (tacno = 1) <> (udeo >= 1 - 1e-9);` and `UPDATE preocene_odgovora SET staro_udeo = IF(staro_tacno, 1, 0) WHERE staro_udeo IS
  NULL AND staro_tacno IS NOT NULL;` (deploy repo `README.md`, "Delimično tačno (izdanje)").
- **Rounding:** every `udeo` and sum of `udeo` the server sends (rang ★ and "Tačno x od y", `Rezultat.zbirUdela`, phone, console, portal, MCP) goes
  through `Ocenjivac.zaokruzi` (0.01, HALF_UP); sums are exact until that point, and the rang compares the rounded ★ it shows.
- **Readers:** a row from an older image has `udeo` NULL, so every reader falls back (`RezultatBuilder.udeoIli`; SQL `COALESCE(udeo, IF(tacno, 1, 0))`):
  stored `udeo`, else `tacno` 1/0, else the snapshot. Readers prefer `udeo`, so a re-grade must write it.
- **Re-grade (`PreocenaOdgovoraService`):** `preoceni` sets `udeo = tacno ? 1 : 0` (ZADATAK: by fields as before, then `udeo` from the overall result), points
  from `Ocenjivac.poeni(udeo, ...)`, and the trail keeps `staro_udeo` (the effective old udeo). The "nothing to change" check compares `udeo` too, so
  `{A}` (0.5) re-graded to `tacno=false` is a real change; `vrati` restores `udeo = staro_udeo` (NULL falls back to `staroTacno ? 1 : 0`). MCP
  `izvodjenja_prezentacije` rounds carry `zbirUdela`, `odgovori_runde` items the effective `udeo` (NULL falls back to `tacno`, rounded; additive); `vodic` `pitanja` describes the scoring of `VISE_TACNIH`.

### Rang tačnosti (leaderboard)

Spec `docs/superpowers/specs/2026-10-28-rang-tacnosti-design.md` (deploy repo). No migration, no new table: everything is computed from rounds,
answers, participants and `zadatak_dodele`. Code: pure `service/uzivo/RangTacnosti` (rules and ordering), `RangTacnostiService` (queries and
aggregation, read-only), `RangPrikazRegistar` (in-memory: which rank is on the projector), `KratakOdgovor` (answer preview), DTOs in `dto/uzivo`
(`RangTacnostiStavka`, `RangPrikaz`, `RangPredavanja`, `UzivoStudenta`, `UzivoStudentaRed`, `UzivoGrupe`).
- **Measure:** the last round of every slide counts (same rule as `StanjeService.bodovniOdgovori`); a PITANJE with a correct answer, or a ZADATAK
  for a participant whose assigned variant has fields (paper work never counts). A participant **owes** a round they answered, or one closed after
  they joined (an open round is owed only once answered). **An unanswered owed round is wrong.** ★: a correct PITANJE 1, a correct ZADATAK the
  level of the assigned variant (snapshot without `nivo` = 2); **since V30 ★ are decimals (partial credit, `udeo` of the answer times that value,
  rounded to 0.01), not whole numbers**. **Order (revision 2026-10-29, Novica): ★ desc, then average answer time (`vremeMs`
  of answered rounds) asc with no answer last, then name; accuracy is shown, never ranked.** The same place for equal ★ and average rounded to
  100 ms. Rows that owe nothing are left out. Every row carries `indeks` (student, canonical `GD5`; `null` for a guest and on the projector).
- **Round that does not count (V29, spec `2026-12-02-runda-ne-racuna-se-design.md` in the deploy repo):** `PitanjeRunda.neRacunaSe`, set only by
  `PUT /izvodjenja/{id}/runde/{rundaId}/ne-racuna-se` (`NeRacunaSeCmd`, key required, unknown field 400; ADMIN; `IzvodjenjeService.neRacunaSe` locks
  the run row, an active run republishes, a finished one too; answers the whole `IzvodjenjeRezultati`, whose `RezultatPitanja` now ends with
  `poslednjaRunda` and `neRacunaSe`). An excluded round stays the last round of its slide (`RangTacnosti.poslednje` is computed first), so the slide
  does not count in that run at all; `Runda.boduje()` is false, and `StanjeService.bodovniOdgovori` (takmičenje points) and the group rank skip it too.
  Command `PRESKOCI` (Shift+→) goes to the next slide without opening a round (`IzvodjenjeService.preskoci`, via `idiNa`), accepted in any phase.
- **Identity across runs:** `s:<studentId>` for logged-in students, `g:<normalized name>` for guests (lower case, no diacritics, `đ`->`d`, one
  space) and only inside one lecture; never across lectures. `IzvodjenjeService`/`StanjeService` keep the old per-run `rangLista` (points,
  takmičenje) unchanged.
- **Endpoints (all ADMIN, outside `/public/**`):** `GET /izvodjenja/{id}/rang` (list; `poeni` only in takmičenje), `GET /predavanja/{id}/rang`
  (`RangPredavanja`: runs with rounds + the lecture aggregate with `izvodjenja` per row), `GET /studenti/{id}/uzivo?predmetId&godina` (one row per
  class: a lecture with all its runs, or a run without a lecture; place in that class's rank, plus the total with `casova`), `GET
  /grupe/{id}/uzivo?predmetId&godina` (rank of the group roster over all its classes; students without a single owed question at the bottom with
  `mesto = null`; guests never). `godina` is the school year (`SkolskaGodina.proveri`, 400 otherwise).
- **Console and projector:** `UcesnikStanje` now carries `tacno`, `vremeMs`, `odgovor` (short preview by `KratakOdgovor`: option letters by `rb`,
  numbers with a decimal comma, text cut to 40 chars, Zadatak fields joined with ` · `) and `odgovorSakriven` for the current round (teacher only).
  `NastavnickoStanje` gained `javniRangTacnosti` (the first `rangBroj` rows, all up to `RangTacnostiService.RANG_PROJEKTOR_MAX` = 30 when
  `null`; without ids and indeks, names short "Ime P." (`kratkoIme`; the full name where two short ones collide); `null` while hidden; before
  `TACAN` the current round is left out, like `javnaRangLista`), `rangPrikaz` (`IZVODJENJE` | `PREDAVANJE` | `null`), `imaRangPredavanja` (the
  lecture has another run with rounds) and `rangBroj` (last field). `RANG_BROJ` (`vrednost` 0 or `null` = all, 1-30, else 400) sets how many rows
  the projector shows; the console sends the teacher's browser preference on load and on change (no DB, `RangPrikazRegistar`, cleared by `ZAVRSI`).
  `RANG_LISTA` (L) toggles the run rank in every run (in takmičenje the projector keeps the points list and the podium), `RANG_PREDAVANJA`
  (Shift+L) the lecture rank (409 `Predavanje nema druga izvođenja.` otherwise); the other key switches, the same key hides; `ZAVRSI` clears it.
  The projector choice lives only in memory (`RangPrikazRegistar`): after a backend restart a shown rank falls back to the run rank. Phones get
  nothing new for others: `javnaRangLista` stays `null` outside takmičenje. **Own accuracy on the phone** (branch `feature/portal-pocetna`):
  `LicnoStanje.tacnih` and `dugovanih` (last two fields) are the participant's own `Zbir` by the same rule (`StanjeService.javnaTacnost`, one
  extra query for `zadatak_dodele` only when the run has a ZADATAK round), with the current round left out until `TACAN` (like `poeni`), in
  every run, takmičenje or not; never anyone else's numbers.
- **Same level in a Zadatak round:** `ZadatakDodelaService.snimak` never mixes levels: without a level on the slide or in the console and with
  candidates of several levels it draws one present level (the `Random` bean, each present level equally) and only its variants, and the snapshot
  carries that `nivo`. `ZadaciSlajdova` warns (`NIVO_NIJE_IZABRAN`) on such a slide in the editor, console and MCP; the console's
  `brojZaOtvaranje` is then the largest per-level count (upper bound).
- Tests: `RangTacnostiTest` (pure rules, short names), `KratakOdgovorTest`, `RangTacnostiDbTest` (two runs of one lecture, guests, projector before/after
  `TACAN`, student card, group, 404/400), plus the command tests in `IzvodjenjeServiceTest`.

### Moderacija uživo (sakrij, utišaj, izbaci, oznake na kartonu)

Spec `docs/superpowers/specs/2026-11-18-moderacija-uzivo-design.md` (deploy repo). Migration `V25__moderacija_uzivo.sql` (idempotent, additive).
- **Mute:** `ucesnici.utisan` (`Utisanje` `PITALICE` | `SVE`, null = may answer) lasts until the run ends (no expiry, no cleanup).
  `PUT /izvodjenja/{id}/ucesnici/{ucesnikId}/utisan` `{"utisan": ...|null}` (ADMIN, run row lock, 410 finished, 404 unknown/expelled). `OdgovorService`
  rejects every answer for `SVE` and only PITANJE rounds for `PITALICE` (`Nastavnik ti je isključio odgovaranje.` on `/user/queue/greske`); the
  assignment of a ZADATAK variant is unchanged. `LicnoStanje.utisan` (last field) is the only new field a phone gets.
- **Hide:** `PUT /izvodjenja/{id}/runde/{rundaId}/sakrij` takes an optional `SakrijCmd.ucesnikId` (key = that participant's normalized text, 404
  `Učesnik nema tekstualni odgovor u ovoj rundi.`). Every student whose answer becomes hidden now gets `SAKRIVEN_ODGOVOR` with the text; un-hiding
  deletes those flags of the round for students whose answer becomes visible again.
- **Expel:** `DELETE /izvodjenja/{id}/ucesnici/{ucesnikId}?predavanje=true|false` (default false; true without a lecture is 400
  `Izvođenje nije pokrenuto sa predavanja.`; expelling an already expelled participant again with `predavanje=true` adds the lecture ban).
  Every expel writes a token ban `zabrane_gostiju` (SHA-256 of the `gfs_uzivo` token, run, and with `predavanje` the lecture), so the same phone
  cannot rejoin as a guest; `PublicUzivoRest` passes the existing cookie to `UcesnikService.prijavi(kod, ime, studentId, stariToken)`, a banned
  token is 403 `Izbačen si iz ovog izvođenja.`, and a successful join copies the old token's bans to the new token (the cookie is overwritten).
  A logged-in student is banned by the flag `IZBACEN_PREDAVANJE` on his card (same 403 in every run of that lecture). `CekiranjeService.stanje`
  never leads a phone into a run of a lecture the student was expelled from. Token bans survive "Ne čuvaj" and are deleted after 2 days by
  `CiscenjePrijave` (the cookie lives 12 h) and with their run/lecture (CASCADE).
- **Flags (`oznake_ponasanja`, `OznakePonasanja`):** only for a logged-in student (guests have no card): `SAKRIVEN_ODGOVOR`, `UTISAN_PITALICE`,
  `UTISAN_SVE`, `IZBACEN`, `IZBACEN_PREDAVANJE`, with subject, lecture, run, round and the presentation name (kept when the run is deleted, FKs
  `ON DELETE SET NULL`; the student FK cascades). Unmuting writes nothing and deletes nothing. `GET /studenti/{id}/oznake-ponasanja` (newest first,
  `OznakaPonasanjaInfo`, 404 `Student ne postoji.`) and `DELETE /oznake-ponasanja/{id}` (204, 404 `Oznaka ne postoji.`), both ADMIN. Deleting
  `IZBACEN_PREDAVANJE` lifts the ban for the other runs of the lecture (the run he was expelled from keeps his expelled row); deleting
  `SAKRIVEN_ODGOVOR` does not unhide the answer.
- **Console state:** `UcesnikStanje` ends with `utisan`, `oznacen` (the student has a flag on this lecture, or in this run when the run has no
  lecture), `brojOznaka` (all his flags; guest 0) and `student` (logged in, has a card), from one aggregate query per snapshot. Students never
  see flags or their count; `JavnoStanje`, the projector and the rank do not change (a muted participant's owed questions count as wrong).
- **Known limits (accepted):** a guest expelled only from this run who rejoins without the cookie (private window, other browser) gets in;
  a lecture expel does not remove a student who is already a participant of another active run of that lecture; a join racing the expel into a
  sibling run can pass.
- Tests: `ModeracijaUzivoDbTest` (mute, hide with flags, expel per run and per lecture, guest by cookie, "Ne čuvaj", card list/delete, states),
  plus `IzvodjenjeRestTest`, `PublicUzivoRestTest`, `NastavnickoStanjeTest`, `UcesnikServiceTest` and the access snapshot.

### Crtanje u izvođenju (drawing over a slide, white board, lecture board)

Spec `docs/superpowers/specs/2026-11-23-crtanje-uzivo-design.md`, contract `docs/superpowers/plans/2026-11-23-crtanje-uzivo.md` (deploy repo).
Migration `V28__crtanje.sql` (idempotent, additive). The console draws; the projector window of the same browser mirrors it over a
`BroadcastChannel` (front only), the server stores each finished stroke and tells other devices that a page changed.
- **Page** = (slide, `PozadinaCrteza` `SLAJD` | `BELA`) of one run, row `crtezi_izvodjenja` (created by the first stroke; "Obriši sve" stores
  `[]`, the row stays and `verzija` grows). The white page is (`izvodjenja.bela_slajd_id`, `BELA`): `EKRAN_BEO` turning white on stores the
  current slide (`null` on PRIJAVA, then `idiNa` stores the first slide it reaches while the screen is white); turning it off does not clear it.
- **Elements** (`ElementCrteza` `{tip, boja, debljina, tacke}`, `TipElementa` OLOVKA, LINIJA, ISPREKIDANA, STRELICA, PRAVOUGAONIK, KRUG,
  ELIPSA) in the 960×540 scene. `CrtanjeJson` reads strictly (unknown field, wrong type = 400 `Neispravan crtež: ...`), `CrtanjePravila`
  checks the limits (color `#RRGGBB`, stored upper-case; width 1–40; coordinates finite within ±2000, rounded to 0.1; OLOVKA 1–5000 points,
  other types exactly 4 numbers; ≤ 2000 elements; stored JSON ≤ 1 MB).
- **REST** (`CrtanjeRest`, ADMIN): `GET /izvodjenja/{id}/crtezi` (non-empty pages for the run overview, slide order, deleted slide last with
  `slajdBroj: null`), `GET|PUT /izvodjenja/{id}/crtezi/strana?slajdId=&pozadina=` (PUT = the whole element list, under the run row lock;
  404 slide not from the run's presentation, 410 finished), `GET /izvodjenja/{id}/crtezi/ranije?slajdId=` (the same slide in other runs of the
  presentation, also runs without saving, newest first, max 5 per background), `GET /predavanja/{id}/tabla?posle=` (204 when nothing newer)
  and `PUT /predavanja/{id}/tabla` (`table_predavanja`, one board per lecture, no presentation needed).
- **Snapshot:** `NastavnickoStanje.crtez` (last field, `CrtezTrenutni {slajdId, pozadina, verzija}`): white screen → the white page (null
  without `bela_slajd_id`), slide shown (also on the black screen) → its SLAJD page, otherwise null. A page PUT publishes `CrtezPromenjen`
  after commit and `UzivoObjavljivac.onCrtez` sends **only** the teacher snapshot at once (no public state, no personal states).
- **Lifetime:** drawings survive "Ne čuvaj" and are deleted with their run (CASCADE); a deleted slide keeps them (FK `SET NULL`). A copied
  presentation has new slide ids, so its runs do not see the original's drawings (accepted).
- Tests: `CrtanjeServiceDbTest` (real MySQL: pages, versions, 400/404/410, white page, snapshot, earlier drawings, delete, lecture board),
  `CrtanjePravilaTest`, `CrtanjeRestTest`, `UzivoObjavljivacTest.crtezIdeSamoNastavnikuOdmah` and the access snapshot.

## Banka zadataka (faza 1)

Per-subject bank of tasks for lectures and tests: a tree of groups, variants of a task (LaTeX text and solution rendered to SVG
for the phone) and the schema of the answers the student types. Phase 1 is the bank itself (REST); phase 2 is the Zadatak slide
(see "Zadatak slide" under Uživo). `koriscenoNaCasu` (variant and group) is true when a variant has a row in `zadatak_dodele` or is in
a round snapshot (drawn, not yet assigned): such a variant or group is not deleted (409 `Korišćeno na času; arhiviraj.`). The SVGs of a
variant with `ikadOdobrena` are never deleted, neither on a new render nor on deletion: round snapshots keep them by UUID (orphan
`RENDER_SVG` rows are accepted). Candidates of a node: `KandidatiZadatka`. Spec and plan:
`docs/superpowers/specs/2026-10-17-banka-zadataka-design.md` and `.../plans/2026-10-17-banka-zadataka.md` in the wrapper repo.

- **Packages:** `entity|repository|dto|rest/banka/` (`GrupaZadataka`, `Varijanta`, `VarijantaPrilog`; `GrupaZadatakaRest`, `VarijantaRest`,
  `PrilogRest`, `PreambulaRest`, `RenderujSveRest`, `BankaPretragaRest`), `service/banka/` (below), `validation/BankaPP`, and the render container
  `latex-render/` at the repo root. `Polje`, `TipPolja`, `OdgovorPolja` live in `dto/banka` (`OdstupanjeTip` is reused from `entity/uzivo`).
  Service classes: `GrupaZadatakaService` (tree), `VarijantaService` (variants, statuses, render flow, attachments, whole-bank render),
  `LatexPreambulaService`, `BankaPretragaService`, and the pure helpers `PoljaJson`, `OcenaPolja`, `LatexDokument`, `LatexPravila`,
  `LatexGreska`, `RenderVarijante` (+ the HTTP client `LatexRender`, `RenderNedostupan`).
- **Tree (`grupe_zadataka`):** one tree per subject **and** `Namena` (`PREDAVANJE` | `TEST`); the root chooses the `namena`, subgroups inherit
  subject and `namena` from the parent (a move stays inside the same subject and `namena`). Depth <= 6 (root = 1), name unique among siblings
  (trim, case-insensitive), `rb` of siblings is 1..n (renumbered on delete, move, reorder). A node is **either a leaf (has variants) or an
  inner node (has subgroups)**: a subgroup under a group with variants and a variant in a group with subgroups are both 409. `tezina` 1-5 is
  `null` for inner nodes and **required for a leaf with variants** (400 on `PUT /banka/grupe/{id}` of a group that has variants, 409 when creating
  a variant in a group without it). A group is deleted only when it has no subgroups (409) and was never used on a lecture (409, phase 2);
  its variants (with attachment rows) and render SVGs go with it, the attachment media stay. `GET /banka/stablo?predmetId&namena` returns the
  whole tree in two queries (`GrupaCvor`: `list`, `brojVarijanti`, `brojAktivnih`, `brojNacrta`, `brojGresaka`; an inner node = sum of its subtree).
- **Variant (`varijante`):** `tekst` (required, <= 20 000 chars) and `resenje` (optional, <= 20 000) are LaTeX **bodies** (no `\documentclass`,
  `\usepackage`, `\begin{document}`), `naziv` <= 120, `odgovori` (JSON, see below), `izvor` `RUCNO` (default) | `CLAUDE` (only at creation),
  `rb` at the end of the group. Status `NACRT` -> `AKTIVNA` (`POST .../odobri`: needs `renderStatus == OK`, else 409 `Varijanta se odobrava tek
  kad je render uspeo.`, and answers complete against the current schema, else 400; also works from `ARHIVIRANA`), `arhiviraj`, `vratiUNacrt`.
  New and duplicated variants are always `NACRT` (a duplicate gets its own render, SVG media belong to one variant). Saving one variant
  (`kreiraj`, `izmeni`, `render`, `dupliraj`) keeps an `AKTIVNA` variant active only if the render succeeds; a failed render drops it to `NACRT`.
  `renderuj-sve` never changes the status: after a bad preamble an `AKTIVNA` variant can be `GRESKA` and keeps showing its last good SVG pair.
  Deleting a variant removes its attachments (media of attachments stay, a duplicate shares them) and its SVG media.
- **Attachments (`varijanta_prilozi`):** <= 10 per variant, `ime` `^[a-z0-9_-]{1,60}$` (the name LaTeX uses: `\includegraphics{ime}`), unique in
  the variant, **`dokument` is reserved** (the render service writes `dokument.tex/.pdf/.log`), the medium must exist and be an attachment
  uploaded through `POST /banka/prilozi` (`PRILOG_SLIKA` PNG/JPEG or `PRILOG_PDF`); a slide image (`SLIKA`, public), GIF, WebP and render SVG are 400
  `Medij nije prilog zadatka.`. All attachments together, as base64 (4/3 of the size) plus text and solution, must stay under 40 MB (the container
  takes a 60 MB body), i.e. about 30 MB of files, else 400 `Prilozi su preveliki za render (ukupno najviše oko 30 MB fajlova).`. `PUT` replaces the whole list (an
  existing name just changes its medium).
- **JSON schema of `polja` (`grupe_zadataka.polja`, text column, `[]` = work on paper)** is a list of `Polje {kljuc, oznaka, tip, odstupanje,
  odstupanjeTip, jedinica, zanemariVelicinu, zanemariRazmake, opcije[{id, tekst}]}`; <= 10 fields, `kljuc` `^[a-z][a-z0-9]{0,9}$` and unique,
  `oznaka` 1-200 chars (a plain description, e.g. `Dekadna vrednost`; a list letter `a)` only when the task text itself has parts with
  those letters, never on a one-field schema: the projector and the overview hide the label of a single field, the phone strips a
  leading `a) ` there; the MCP guide `vodic-banka.md` teaches the same, `VodicTest.vodicBankaUciOznakeBezSlova`), `tip` one of `BROJ` | `TEKST` | `JEDAN_TACAN` | `VISE_TACNIH`. `BROJ`: `odstupanje` >= 0 (default 0)
  with `odstupanjeTip` `APSOLUTNO` (default) | `PROCENAT`, `jedinica` <= 30. `TEKST`: `zanemariVelicinu` and `zanemariRazmake` (default `true`),
  `zanemariVodeceNule` (last component of `Polje`, default off; stored only when `true`, so an existing schema column stays the same):
  `01111111` = `1111111` (`OcenaPolja.bezVodecihNula`: zeros at the start, after an optional sign, followed by a letter or digit, so
  `0.101` stays). Only where a leading zero does not change the result (sums, differences, conversions in a base); never for a
  fixed-width representation (complement, 8 bits), where `00000101` is not `101`. It is part of the round snapshot like every
  schema property, so a round graded before it keeps its result until it is regraded.
  `JEDAN_TACAN`/`VISE_TACNIH`: 2-6 `opcije`, text 1-200 (may hold `$formula$`); the option `id` is stable inside the group and an option
  without an id gets the next one above the largest id given in the request **and** the largest stored for the same key (`PUT` of a group,
  under the lock: `BankaPP.normalizujPolja(polja, sacuvana)`), so a client that omits ids (MCP) never gets the id of an option removed in the same
  `PUT`, and an answer that pointed at it is dropped instead of moving to the new option. **Contract for clients (front, MCP agent): a `PUT` of a
  group must echo the `id` of every existing option it keeps.** An option sent without `id` is a NEW option (fresh id above the stored maximum),
  and the old option it may look like is removed together with every answer that pointed at it; `AKTIVNA` variants that lose an answer drop to
  `NACRT` (see "Schema change" below). Renaming an option = same `id`, new `tekst`. A deleted id is not remembered beyond the stored schema: a
  later `PUT` can reuse an id that no option and no answer of the group refers to any more (the removal already cleared those answers). Whole column <= 65 535 bytes
  (400 `Šema polja je prevelika.`; `odgovori` the same, `Odgovori su preveliki.`).
  **`odgovori` (`varijante.odgovori`, `{}` for a paper group)** is an object `kljuc -> OdgovorPolja {broj | prihvatljivi | tacna | tacne}` with
  exactly the property of the field type: `BROJ` `broj` (finite), `TEKST` `prihvatljivi` (1-10 strings, 1-200 chars), `JEDAN_TACAN` `tacna` (an option
  id), `VISE_TACNIH` `tacne` (non-empty set of option ids). Every key of the schema must be answered and no other key is allowed (400).
  `PoljaJson` reads both **strictly** (own Jackson mapper like `PlatnoJson`: unknown property, `null` element or value, wrong type, duplicate key,
  trailing tokens, number-for-string are 400 `Neispravan format podataka.`; the `@JsonDeserialize` on `GrupaCmd.polja` and `VarijantaCmd.odgovori`
  applies it to requests) and the stored columns **leniently** (unknown properties tolerated after a rollback). `BankaPP` holds all the rules
  (use `proveriPolja(normalizujPolja(polja))`, lengths in code points). `OcenaPolja.tacno(polje, ocekivano, dato)` scores one field (pure, never
  throws): `BROJ` with `Normalizacija.broj` (comma or dot) within the absolute/percent tolerance, `TEKST` through `Normalizacija.tekst`
  (case, Cyrillic to Latin, diacritics, spaces), `JEDAN_TACAN` by id, `VISE_TACNIH` as a set; a task is correct when all its fields are (the caller
  combines them; phase 2 uses it, phase 1 only ships it).
- **Schema change (`PUT /banka/grupe/{id}` with `polja`)**, under the locks, adjusts the group's variants: changing the **type** of an existing
  key is 409 while the group has an `AKTIVNA` variant (nothing is written); otherwise each variant keeps only the answers that are still valid
  for the new field (`BankaPP.proveriOdgovore` per field): a removed field, a changed type and a removed correct option delete the value (in every
  variant, also `ARHIVIRANA`); an `AKTIVNA` variant missing a value afterwards (e.g. an added field) becomes `NACRT`; `NACRT` and `ARHIVIRANA`
  keep their status (an archived variant is never pulled back); the render is untouched. **`polja: null` (or absent) = schema and answers unchanged,
  `[]` clears the schema** (the front does GET then PUT of the whole body, also for a rename). `PUT` of a group with variants needs `tezina`.
- **Render flow.** A variant's text and solution are two standalone documents: `LatexDokument.zaTelefon(preambula, telo)` =
  `\documentclass[preview,border=6pt,varwidth=84mm,11pt]{standalone}` + preamble + `\begin{document}` + body + `\end{document}` (84 mm = phone width;
  CRLF/CR become LF; `pomakLinija` converts a line of the document to a line of the teacher's text). The **default preamble**
  (`PODRAZUMEVANA_PREAMBULA`: T1/utf8, amsmath/amssymb, tikz with `automata,positioning,arrows.meta`, graphicx, booktabs, enumitem) is replaced
  per subject by `predmeti.latex_preambula` (`GET|PUT /predmeti/{id}/latex-preambula`, body `{preambula}`; empty/`null` and a text equal to the
  default (also with CRLF) = default, stored as `null`; <= 50 000 chars; `LatexPreambulaService`). A new non-default value is first **test-rendered**
  (`RenderVarijante.proveriPreambulu`: the phone document with the new preamble and the body `Proba preambule.`, outside any transaction and lock):
  a compile error is 400 `Preambula se ne kompajlira (linija N): <poruka>` (N = line in the preamble; without `(linija N)` when the error is not in
  the preamble), a renderer that is down 503, and nothing is saved in either case; going back to the default is not rendered. A **changed** value
  then runs `VarijantaRepository.ponistiHashPredmeta` (bulk `render_hash = null` for the whole bank of the subject) in the same short write
  transaction, the same value touches nothing. `LatexPravila` is the **deny-list** (`\write18`, `\input@path`, `\input`,
  `\include`, `\openin/out`, `\read`, `\write`, `\immediate`, `\csname`, `\directlua`, `\InputIfFileExists`, `\@input`, `\lstinputlisting`,
  `\verbatiminput`, `\includepdf`, `\includepdfmerge`, `\includegraphics` with anything but a bare attachment name, `file:` URLs, `^^`; body-only: `\usepackage`,
  `\RequirePackage`, `\documentclass`, `\begin/\end{document}`, `\catcode`; the preamble may load packages): **only early help with a clear message**
  (400 `Komanda \x nije dozvoljena.`, checked for text and solution before any call), the security boundary is the container (below).
  `RenderVarijante.renderuj` renders the text, then the solution (only when not blank), each to its own SVG (`format svg`, attachments loaded once and
  sent as `{ime, ekstenzija, sadrzaj base64}`); an error in either part makes the whole render fail with that part and the line relative to it
  (a failed solution still returns the task SVG, which `render-proba` shows; a saved variant does not store it and keeps its last good pair).
  **`render_hash`** = SHA-256 hex over `RenderVarijante.RENDER_VERZIJA` (bump it whenever `LatexDokument.OMOT` or anything else that changes the
  output for the same input changes, so every hash goes stale and `renderuj-sve` re-renders), the preamble actually used (`LatexDokument.preambulaIli`),
  text, solution (`null` = empty) and the attachments sorted by name as `ime:medijId`, joined with `\u0000`; the **cache** rule: same hash as the variant's *own* last render and `OK`
  = no render. `render_status` `CEKA` | `OK` | `GRESKA`; on `GRESKA` the old SVG stays and `render_greska` holds `<deo>:<linija>: <poruka>`
  (`deo` `tekst`|`resenje`, line may be empty, e.g. `resenje:12: Undefined control sequence.`; without a part just the message; message from the
  `dokument.tex:N:` log line via `LatexGreska.izLoga`, else the service's own, else a generic one; a 4xx of the service is a generic message and
  the body goes to the log). Success saves new `RENDER_SVG` media (`zadatak-<id>.svg`, `resenje-<id>.svg`) and only then deletes the old ones
  (their files after commit; a failed commit leaves the variant on the old SVG with its file and removes the new files).
  `LatexRender` is the HTTP client of the container (`gfs.latex.url` = env `GFS_LATEX_URL`, default `http://localhost:8800` for dev; in compose
  `http://latex:8800`; `gfs.latex.timeout-sekunde` 30, the service gets 10 s less, at least 10; HTTP/1.1; no `RestClient.Builder` bean on purpose).
  A failed compilation is **state, not an exception** (`ok=false` -> `GRESKA`); a service that is down, 5xx or answers without content is
  `RenderNedostupan` (503 `Render servis nije dostupan.`) and **aborts the whole request, nothing is written** (the front keeps the input and retries).
- **Render happens before the locks.** Writes (`kreiraj`, `izmeni`, `dupliraj`, `render`) are three steps: (1) check the command and read what is
  rendered in a short read-only transaction, no lock; (2) render outside any transaction (up to 2 x 30 s); (3) a short write transaction under
  the locks that re-checks the group/answer rules and the hash of the locked content with the *current* preamble, writes `render_hash` of what was
  really rendered and swaps the SVG media. If the input changed between (1) and (3) (preamble, concurrent write) the write renders again under the lock
  (rare). Those methods are `@Transactional(propagation = NOT_SUPPORTED)` and open the short transactions through `TransactionTemplate`
  (`citaj`, `pisi`: READ COMMITTED, `em.clear()` first because open-in-view keeps one `EntityManager` per HTTP request); the annotation-driven
  `obrisi/odobri/arhiviraj/vratiUNacrt` do not clear it. Front nginx needs `proxy_read_timeout 120s` for `/api/` (render 2 x 30 s plus upload exceed 60 s;
  create/duplicate are not idempotent, so a 504 plus retry would duplicate).
- **`POST /banka/predmeti/{id}/renderuj-sve`** (after a preamble change): synchronous, one call is one step. `VarijantaService.renderujSve` picks
  the candidates (the stale ones: hash differs or render `CEKA`; **only when there is none**, those whose last render of the same content failed,
  so the multi-call flow after a preamble change renders and counts each failure once, while a manual call with nothing stale retries them), renders at most
  **200** per call and starts no new one after **40 s** (`Clock`); each variant is its own read, render (no lock) and short write transaction
  (writes only if the locked content still has the rendered hash and nobody refreshed it meanwhile). A failed render writes only `GRESKA` and
  the message: **no status change** (one typo in the preamble fails every variant; the active ones keep their last good SVG). Response
  `{renderovano, neuspelo, preostalo}`: `renderovano` counts successful renders, `neuspelo` the `GRESKA` written in this call, `preostalo` only
  stale variants not reached, so the front calls until `preostalo == 0` and always stops. **One call per subject at a time** (in-memory try-lock
  per `predmetId`, one backend, released in `finally`): a second one is 409 `Render cele banke za ovaj predmet je već u toku.`. Candidates come from one
  fetch-join query (`svePredmeta`: group with ancestors and subject, SVG media, attachments with media). A **bad variant** (a `SystemException`
  that is not 503, e.g. an attachment without a file or a command the deny-list forbade meanwhile, or any other `RuntimeException`) is marked
  `GRESKA` with its message (or `Render nije uspeo.`) and the loop goes on; the mark is skipped if the
  locked variant already has the same hash and `OK`. **Infrastructure errors abort the loop and mark nothing**: `RenderNedostupan` (503),
  `DataAccessException`, `PersistenceException`, `TransactionException`, `UncheckedIOException` (e.g. a full disk while writing an SVG must not
  mark the whole bank as failed); what was already written stays.
- **`POST /banka/render-proba`** (`{predmetId, tekst, resenje, prilozi}`): the editor's preview and Claude's check, nothing saved; same rules as a
  write, the subject's preamble, `{ok, svg, resenjeSvg, greska, deo}` with the SVG as text; when only the solution failed it is `ok=false`,
  `deo=resenje` **with** the task `svg`. At most **3 at once per backend** (`Semaphore`, not waiting), the fourth gets 429 `Previše proba u isto
  vreme.` (the container compiles at most 4 at once, so one slot stays free for saves).
- **Media kinds (`mediji.vrsta`, V11, default `SLIKA`, `varchar(20)`):** `SLIKA` (slides, questions via `POST /mediji`: PNG/JPEG/GIF/WebP),
  `PRILOG_SLIKA` and `PRILOG_PDF` (**only** through `POST /banka/prilozi`, multipart `fajl`, PNG/JPEG resp. PDF by magic bytes, <= 10 MB; `POST /mediji`
  still refuses a PDF) and `RENDER_SVG` (written by the server only, `MedijService.sacuvajRender`). The render reads attachments by id whatever the
  kind (only `PRILOG_*` can get there). `GET /public/mediji/{uuid}` (`PublicMedijRest`) is **fail-closed**: a `switch` on `vrsta` serves `SLIKA` as
  before and `RENDER_SVG` with `Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; img-src data:` (`data:` images, i.e. raster
  attachments embedded in the SVG, render when the SVG is opened top-level; they cannot run scripts) plus `nosniff`, long cache; any other value
  (`PRILOG_SLIKA`, `PRILOG_PDF`, future kinds) is 404 `Slika nije pronađena.`, the same answer as for an unknown id: attachments are never public
  (an attachment of the solution can show the answer). Slide and question images accept only `SLIKA` (see "Media" above).
- **Lock order (invariant, extends the Uživo one):** **subject row -> group row(s) -> variant row**. `GrupaZadatakaService` takes the subject
  (`PredmetRepository.findByIdForUpdate`) first for every tree change (siblings, `rb`, depth, move are serialised per subject; only the holder of the
  subject row ever holds several group rows) and a group row when the group gets a child, changes or is deleted. `VarijantaService` locks the
  group row (`GrupaZadatakaRepository.findByIdForUpdate`), then the variant row, holds **at most one group, never locks the subject after a group
  and never writes `grupe_zadataka` columns** (not even `izmenjeno`), so the leaf/inner rule and the answers-vs-schema check cannot race with a tree
  change. `LatexPreambulaService.postavi` renders before any lock, then in its write transaction takes the subject row and runs the bulk
  `ponistiHashPredmeta` (`update varijante v join grupe_zadataka g ... where g.predmet_id = ?`), which X-locks the subject's variant rows and reads
  the group rows through the secondary index `idx_grupe_zadataka_stablo` (shared locks on that index, which do not conflict with the X lock
  `findByIdForUpdate` takes on a group's primary key; checked on MySQL 8.0). No cycle: `GrupaZadatakaService` takes the subject row before anything
  else (so it waits holding nothing), and a `VarijantaService` transaction holds at most one group and one variant and never waits for anything
  the preamble transaction holds except that variant. If the bulk update ever reads group rows by primary key (a plan change) or `VarijantaService`
  starts writing group columns, lock the subject's group rows first. Hibernate does not refresh an entity read before a
  lock, so only scalar ids are read before locking (`findPredmetId`, `findGrupaId`) and `VarijantaService` clears the persistence context at the
  start of each of its own transactions. Writes run in READ COMMITTED like the rest.
- **REST surface, all behind basic-auth and none under `/public`** (the staging regex opens `api/public/` automatically): under `/banka`:
  `GET /stablo`, `POST /grupe`, `GET|PUT|DELETE /grupe/{id}`, `POST /grupe/{id}/premesti` (`{roditeljId, rb}`), `PUT /grupe/redosled?predmetId&namena[&roditeljId]`
  (`{ids}` = all children, else 400), `GET|POST /grupe/{id}/varijante`, `GET|PUT|DELETE /varijante/{id}`, `POST /varijante/{id}/{odobri|arhiviraj|vrati-u-nacrt|render|dupliraj}`,
  `POST /render-proba`, `POST /prilozi`, `POST /predmeti/{id}/renderuj-sve`, `GET /pretraga` (variants across the bank: `predmetId`, `namena`, `status`,
  `q` of at least 2 chars in name/text/group name else 400, paging 25/100, `sort` `izmenjeno` (default desc) or `naziv`, each row carries the group path);
  and `GET|PUT /predmeti/{id}/latex-preambula` (the `preambula` key is required, an unknown key is 400, so `{}` cannot wipe it).
  Group/variant DTOs: `GrupaCmd`/`GrupaDetails`/`GrupaCvor`, `VarijantaCmd`/`VarijantaInfo`/`VarijantaDetails` (carries `renderStatus`,
  `renderGreska` + `renderDeo`, `svgId`, `resenjeSvgId`, attachments). `svgId`/`resenjeSvgId` are media ids shown through
  `GET /api/public/mediji/{id}` (an unguessable UUID, like slide images), so a rendered solution is public to whoever has the id. Errors are
  `SystemException`s with Serbian messages.
- **`latex-render/` (the render container `gfs-latex`, spec 3.1):** Debian bookworm-slim + TeX Live + poppler, `server.py` is Python 3 stdlib (no pip,
  no secrets, public repo). `POST /render {format svg|pdf, tex, prilozi, timeoutSekunde}` -> `{ok, svg|pdf, greska{linija, poruka}, log}`, `GET /zdravlje`.
  `pdflatex -no-shell-escape` with `openin_any=p openout_any=p`, `prlimit`, at most 4 compilations at once, `pdftocairo -svg`. Env (all validated, exit 2
  when out of range): `RENDER_PORT` 8800, `RENDER_MAX_TIMEOUT` 60, `RENDER_MAX_OUTPUT` 5 MB, `RENDER_MAX_BODY` 60 MB. **The container is the security
  boundary**, the deploy wrapper runs it with an `internal` network (no internet), `read_only`, `tmpfs /tmp`, `cap_drop ALL`, `no-new-privileges`,
  memory/CPU/pids limits, no volumes, no env file, no host ports. CI runs `bash latex-render/test/smoke.sh` (builds the image and checks API, isolation and
  limits) after `docker build -t gfs-backend-ci .` (the build is about 3 minutes longer for the TeX Live image). Everything about the service, API errors and
  the isolation: `latex-render/README.md`. Locally: `bash latex-render/test/smoke.sh`.
- **Tests:** unit tests need nothing (`LatexDokumentTest`, `LatexPravilaTest`, `LatexGreskaTest`, `LatexRenderTest` with `MockRestServiceServer`,
  `RenderVarijanteTest`, `OcenaPoljaTest`, `PoljaJsonTest`, `GrupaZadatakaServiceTest`, `VarijantaServiceTest` (Mockito with fake repositories over lists),
  `LatexPreambulaServiceTest`, the `rest/banka/*RestTest` `@WebMvcTest`s and `PublicMedijRestTest`). **`BankaRepositoryDbTest`, `GrupaZadatakaServiceDbTest`,
  `VarijantaServiceDbTest`, `LatexPreambulaServiceDbTest` and `BankaPretragaDbTest` need a real MySQL** (`SPRING_DATASOURCE_URL=jdbc:mysql://localhost:3307/gftest`,
  the throwaway `gfs-redizajn-mysql`, never `shared-mysql`): they are `@SpringBootTest` without `@Transactional`, commit for real, mock only `LatexRender`
  (fixed SVG) and clean up through JDBC; the locking tests use real second transactions.

## MCP za Claude-a

Claude in Claude Code on novica-dev talks to an MCP server built into this backend: it fills the task bank with drafts (with
a PNG of the render), reads and edits presentations and, when Novica clearly asks, approves drafts and re-grades answers of a finished
run; Novica reviews the drafts on the front's `/banka/pregled` (one by one or "Odobri sve"). Levels of change and which tools need a person's
confirmation: spec `2026-11-04-mcp-nivoi-potvrde-design.md`, `README.md` "Nivoi izmena" in the wrapper repo. Spec and plan (project A1): `docs/superpowers/specs/2026-10-18-mcp-nastava-design.md` and
`.../plans/2026-10-18-mcp-banka.md` in the wrapper repo; projects B (slide "Zadatak") and A2 (editing slides) extend it
through the plan's "Tačke proširenja za B i A2".

- **Server:** Spring AI 2.0.1 **stateless** (`protocol=STATELESS`, `type=SYNC`: every `POST /mcp` gets one JSON answer, no
  SSE, so nginx needs nothing), tools only (resources, prompts, completions off). `McpKonfig.StatelessServer` builds the server
  itself (`McpServerStatelessAutoConfiguration` is excluded in `GfsSystemApplication`) with `validateToolInputs(false)` (the
  SDK's schema check would answer in technical English before `McpOmotac`), a transport JSON mapper that keeps `null` in maps
  (merge patch needs `"opis": null`) and `immediateExecution` (the tool runs on the request thread and sees request
  attributes). Server instructions (`initialize`, <= 4 000 chars) are `resources/mcp/uputstva.md`, read as UTF-8 by a bean
  post-processor (Boot reads `.properties` as ISO-8859-1); the `vodic` tool serves `mcp/vodic-{banka,pitanja,pravila,ankete,nastava}.md`
  (`VodicTema`, <= 16 000 chars each, read at startup).
- **Properties, also in the test `application.properties`** (it shadows the main file; without them a STREAMABLE server or
  nothing starts): `spring.ai.mcp.server.*` (protocol, type, `name=gfs`, version, `streamable-http.mcp-endpoint=/mcp`,
  capabilities off, `request-timeout=120s`), `gfs.mcp.kljucevi=${GFS_MCP_KLJUCEVI:}` (test: the synthetic key's hash) and
  `gfs.okruzenje=${GFS_OKRUZENJE:LOKALNO}` (test `TEST`, compose `PROD`/`STAGING`, returned by `kontekst`).
  `application-server.properties`: `logging.level.io.modelcontextprotocol=WARN` (no message bodies) and
  `org.springframework.ai.mcp=INFO`. Never set `spring.ai.mcp.server.enabled`: `McpUkljucenje` (`META-INF/spring.factories`,
  highest-priority property source) switches MCP on exactly when `gfs.mcp.kljucevi` has entries.
- **Key and filter:** the client key is `gfs_` + 43 base64url chars; the server knows only `oznaka:sha256hex` entries
  (`McpKljucevi`, comma-separated, several = rotation; a bad entry fails the start and the message names only its index).
  `McpKljucFilter` (`FilterRegistrationBean`, patterns `/mcp` and `/mcp/*` from the endpoint property): no keys -> 404 (and no
  MCP route at all), missing or wrong `Authorization: Bearer <key>` -> 401 `{"reason":"Neispravan MCP ključ.","time":...}` with
  `WWW-Authenticate: Bearer` (constant-time compare over all entries); success puts the key label into a request attribute
  (`McpZahtev`). The header is never logged; there is no lockout by IP (256-bit key, `X-Forwarded-For` is chosen by the
  client). Startup check `McpKonfig.mcpProvera`: MCP on with a protocol other than STATELESS, or a `RouterFunction` route outside
  the filtered path, fails the start. Backend paths are only `/mcp`, `/mcp/prilozi`, `/mcp/slike` (nginx `/api/mcp...`),
  **never under `/public/**`**.
- **Changing what exists (V24):** slide edits go through `PrezentacijaService.*IzSerije`, always under the presentation lock (`zakljucajZaKloda`, 409 while a run is active), and
  `IstorijaSlajdova` writes the state before the change to `slajd_izmene` (50 per slide, BRISANJE rows are kept; `vrati_izmenu` restores, a deleted slide under a new id at the same `rb`).
  `slajdovi.verzija` rises only on Claude's writes, never on the teacher's `PUT`, so the editor's `switchMap` autosave never conflicts with itself; a `PUT` with a different `verzija`
  is 409 `Slajd je u međuvremenu izmenjen.`, a `PUT` without it passes (older front). `zameni_platno` guards with `otisak` (hash of the column) instead. A CRTEZ layer sent without `potezi` keeps the saved strokes when id and
  size match (numbers compared by value: `300` equals `300.0`) (`saPotezima`), else it becomes an image with a warning. A slide with rounds or `prikazani_slajdovi` rows is 409 for `obrisi_slajd`: deleting it loses those
  links (rank of an earlier class may change, students stop seeing it) and `vrati_izmenu` restores only the content, so it goes through the confirmed `obrisi_koriscen_slajd`. A ZADATAK snapshot whose group is gone is restored without a group (the `ON DELETE SET NULL` state).
  Bulk bank actions (`VarijantaService.odobriVise` for NACRT only, `povuciOdobrenje`, `arhivirajVise`, `promeniNivoVise`, at most 200) are `NOT_SUPPORTED`: every variant is its own transaction and a refused one lands in `preskocene`, so
  one bad variant never rolls back the rest. `odobri` marks the archived original with `zamenjena_kopijom_id` (any other status change clears it), and `povuci` reactivates only an original marked by that copy, after the same checks as approving.
  `PreocenaOdgovoraService` is the only MCP path to student answers: finished runs only, under the run lock, updates `tacno`, `poeni` and the `polja` JSON and leaves a row in `preocene_odgovora` with all it needs for an exact undo
  (`vrati_preocenu`). Rank reads those rows, and `RezultatBuilder` and `ZadatakRezultatBuilder` prefer the stored grade to the snapshot, so "Tačno X od Y" and the value chips follow a re-grade.
- **With the login (Spring Security, `security/`):** MCP is its own access class (`PristupMatrica.mcp()`: exactly those three
  paths, any method, no prefix) with its own chain `SecurityConfig.mcpLanac` (`@Order(1)`: `permitAll`, no teacher session, no
  origin check, CORS and the anonymous filter explicitly disabled (so a later CORS bean never opens `/mcp` to browsers), no CSRF, stateless; the start fails unless the endpoint property is `/mcp`). `McpKljucFilter` (order
  `HIGHEST_PRECEDENCE + 10`) runs before the Spring Security filter (`-100`) and stays the only authority there; any other path
  under `/mcp` goes through the main chain as ADMIN, so the key opens nothing else and a teacher cookie alone never opens MCP
  (`security/McpLanacIT`, `McpLanacIskljucenIT`, real Tomcat).
- **Package `mcp`:** `alati/` (`KontekstAlati`, `BankaAlati`, `VarijanteAlati`, `PrezentacijaAlati`, `IzvodjenjaAlati`, `FajloviAlati`, `AnketeAlati`,
  `StudentiAlati`, `NastavaAlati`, `OceneAlati`; 100 `@McpTool` methods, Serbian snake_case ASCII names, object parameter types (`Long`, `Boolean`), never primitives, every write tool takes a
  required `serija`), `servis/` (facades `McpKontekst`, `McpBanka`, `McpPrezentacije`, `McpFajlovi`, `McpIzvodjenja`, `McpAnkete`, `McpStudenti`, `McpNastava`, `McpOcene`, the MCP DTO records `Mcp*` and the helpers
  `McpSlika`, `PrezentacijaPregled`, `PlatnoPregled`, `VodicTema`, `ZahtevSlike`), `rest/McpUploadRest`, and the core
  `McpKonfig`, `McpKljucevi`, `McpKljucFilter`, `McpUkljucenje`, `McpOmotac`, `McpGreske`, `McpPoziv`, `McpZahtev`, `McpPatch`,
  `McpOdgovor`, `McpLinkovi`, `McpBudzet`. Tools are thin and **never `@Transactional`**: the body is
  `return McpGreske.izvrsi("<alat>", serija, poziv -> odgovor.json(fasada.metoda(...)))`, where the lambda may also log ids
  (`poziv.id`) and read raw arguments through `McpPatch`, but holds no logic of its own; the facades are the only place MCP
  touches existing services.
- **Access boundary (fail-closed tests):** `McpOpsegTest` (ArchUnit over the main classes): tools depend only on facades and
  the rest of `mcp`, DTOs, exceptions, entity enums and the MCP/Spring AI API; nothing in `mcp` touches repositories,
  `EntityManager`, JDBC, the context or bean factory, non-enum entities or REST controllers; no field or setter injection; every
  call from `mcp` into `service..` is listed in `DOZVOLJENE_METODE` (`Vlasnik.metoda(Tip, Tip)`, service beans) or
  `DOZVOLJENI_POMOCNICI` (static pure helpers), and none of the spec's forbidden methods (single `VarijantaService.odobri/arhiviraj/
  vratiUNacrt`: MCP has only the bulk `odobriVise`, `povuciOdobrenje`, `arhivirajVise`; `PrezentacijaService.obrisi`, whose MCP form is `obrisiIzSerije`, `MedijService.obrisi/sacuvajRender`, `LatexPreambulaService.postavi`, students,
  grades, tests, ...) may be listed. `McpFasadeTest.METODE` pins the public methods of every facade. Plain data records a service
  returns to a facade live in `dto..` (`SlikeRendera`, `UpisVarijante`, `ProbaSaSlikom`), not in `service..`.
  **`McpAlatiTest.OCEKIVANO`** pins every tool with its annotations (`readOnlyHint`, `destructiveHint`, `idempotentHint`,
  `openWorldHint=false` everywhere, `_meta` `anthropic/requiresUserInteraction` through `TraziPotvrdu` for `obrisi_*`,
  `ponisti_seriju`, `ukljuci_temu`, `izmeni_polja_grupe`), the full name length, the series check, and that the description of
  every non-idempotent write ends with `McpAlati.NE_PONAVLJAJ`. A new tool = a row there, its facade method in
  `McpFasadeTest.METODE` and, for a new service call, a row in `DOZVOLJENE_METODE`.
- **Everything the teacher does (since 2026-12-08, spec `2026-12-08-mcp-sve-design.md` in the wrapper repo):** `StudentiAlati`/`McpStudenti`
  (groups, students, intake, notes, WA link, dictated code, account actions), `NastavaAlati`/`McpNastava` (lectures and activities, timetable and
  termini, dashboard, notifications, practice, run results) and `OceneAlati`/`McpOcene` (homework, paper tests, online test, grading coefficients
  and publication). **Personal data:** these facades return a `JsonNode` built with the app `JsonMapper` and strip the keys `email`, `brojTelefona`,
  `datumRodjenja`, `opstina` and `token` at every depth (fail-closed: a DTO that later nests a `StudentInfo` or an intake session cannot leak them);
  only `student_licno` returns contacts, notes and behaviour flags. Absence reasons only with `razlozi: true`, notification `ip` never, online-test
  solution SVG ids never. Thirteen of them are card tools (`TraziPotvrdu`): everything that changes a grade, what students see or get by mail, or a
  student account. `McpOpsegTest.ZABRANJENE_KLASE` keeps sessions, student login, attempts, app keys, mail, LTI, student identity and the live-run
  internals forbidden, and `ZABRANJENE_METODE` the deletes of lectures, homework, tests and timetables plus live-run commands and moderation.
  `StudentNalogServis.kodZaDiktiranje`/`posaljiKod` are `Propagation.NEVER`: facades are not transactional, keep it that way. The `vodic` topic
  `nastava` (`mcp/vodic-nastava.md`) is the guide; `DB` tests `StudentiAlatiDbTest`, `NastavaAlatiDbTest`, `OceneAlatiDbTest` check every read for
  the test student's mail and phone.
- **Arguments:** `McpOmotac` wraps every stateless tool spec before Spring AI binds the arguments: a key outside the tool's
  schema or inside an object argument (by the parameter's Java type) is `Nepoznato polje 'slajd.pitanje.x'.`, a wrong type or
  `null` for a primitive is `Neispravan format podataka.`, as is a binding error before the method; an exception outside the
  tool is `Sistemska greška.`; in all these cases the tool is not called (`ishod=neispravni-argumenti`). Inside the tool
  `McpPatch` reads the raw arguments: `promena` is a merge patch (RFC 7386: absent = unchanged, `null` deletes only a deletable
  field, otherwise `Polje 'x' se ne briše.`; value type `utility/Promena`), `strogo` a strict object.
- **Errors and log (`McpGreske.izvrsi`):** a write tool checks `serija` first (`utility/Serija`, `^[a-z0-9-]{3,60}$`, same check
  for REST; otherwise `Serija mora imati 3 do 60 malih slova, cifara ili crtica.` and nothing runs); a `SystemException` becomes
  `isError` with its Serbian message, anything else `Sistemska greška.` (detail only in the ERROR log). **Exactly one INFO line
  per call**, `MCP alat=<alat> kljuc=<oznaka> serija=<s> ids={...} trajanjeMs=<n> ishod=ok|greska-<kod>|sistemska`, never
  arguments or content (LaTeX, slide text); a 401 logs only `MCP zahtev odbijen: neispravan ili bez ključa`; uploads log
  `MCP upload=prilog|slika kljuc=... serija=... id=... vrsta=... velicina=...`. `McpDnevnikDbTest` checks that the output of a 401
  and of a successful write never contains the key pattern `gfs_[A-Za-z0-9_-]{43}`, `Bearer` or content from the arguments.
- **Results and limits:** JSON in the first text block (`McpOdgovor`, the app `JsonMapper`), an optional note in a second text
  block and at most one PNG. A text over `McpOdgovor.MAX_ZNAKOVA` = 28 000 chars logs a WARN: lists are paged (`McpStrana`,
  `strana` 1-based; 25 in `pretraga_banke`, 20 in `domaci_tekstovi`; `prezentacija` pages so that each page fits). MCP DTOs never
  carry `svgId`/`resenjeSvgId` (public URLs) or drawing strokes (`potezi`). Links (`McpLinkovi`, base = first URL of
  `gfs.front.url`): `/banka/varijante/{id}`, `/banka/grupe/{id}`, `/prezentacije/{id}`, `/banka/pregled?serija=<encoded>`. Daily
  budget per key label (`McpBudzet`, in memory, reset at midnight by the `Clock`): 2 000 creations (groups, variants, slides,
  presentations) and 200 MB of uploads, charged before the write; over it 429 `Dnevni limit za Kloda je potrošen.`.
- **Images and the time limit:** the PNG comes from the **same compilation** as the SVG: `gfs-latex` takes
  `formati: ["svg","png"]` (`pdftocairo -png -scale-to 1400`, see `latex-render/README.md`), `LatexRender.renderuj(List<String>
  formati, ...)` and `RenderVarijante.renderuj(..., svg, png)`; a reply without every requested format is `RenderNedostupan`,
  never a partial success. `McpSlika` joins task and solution (grey line between) and scales down to a longer edge of 1568 px;
  the PNG is never stored. An image is returned only with `slika: true`; for a group of `namena` TEST it shows only the task
  unless `slikaResenja: true`, for PREDAVANJE task and solution; `proba_rendera` always includes a sent solution. `varijanta`
  with an image and `proba_rendera` render PNG only, through the 3 probe slots (`VarijantaService.slika`, `probaSaSlikom`,
  nothing written). A tool is designed to finish within `McpPoziv.ROK` = 90 s (the front nginx waits 120 s, and a 504 after a
  write would make Claude retry). No timer enforces it: it holds because a write renders at most 2 x 30 s and an extra image
  render starts only while the call is under 30 s (`imaVremenaZaSliku`); DB lock waits come on top, and a new tool must fit the
  same budget. An image that does not arrive (time, 503, 429, unreadable PNG) is not an error: the tool succeeds and
  the note says `Slika nije stigla na vreme.`.
- **Variants for Claude (`VarijantaService`: `kreiraj(grupaId, cmd, serija, png)`, `izmeniDelimicno`, `dupliraj(id, serija)`,
  `obrisiSopstveniNacrt`):** Claude creates drafts only (`NACRT`, `serija`). Every row these methods create (`kreiraj`,
  `dupliraj`, the copy of `izmeniDelimicno`) gets `izvor` CLAUDE from the service itself, whatever `cmd.izvor()` says
  (`VarijantaServiceMcpDbTest.mcpKreiranjeIDuplikatSuUvekClaude`), so a new MCP facade cannot create a RUCNO draft by passing a
  command without `izvor`; the REST `kreiraj(grupaId, cmd)` keeps `cmd.izvor()` or RUCNO and `dupliraj(id)` keeps the
  original's `izvor`.
  It changes in place and deletes **only its own never-approved draft** (NACRT + CLAUDE + `ikadOdobrena=false`; deleting
  anything else is 409 `Klod briše samo svoje neodobrene nacrte.`). Editing any other variant (Novica's, or one approved
  once) creates a **copy instead**: a new CLAUDE draft of the series at the end of the same group, `zamenjuje` = the original,
  patch applied, original untouched. `odobri` sets `ikadOdobrena` (kept after `vratiUNacrt`), and approving a copy archives the
  original in the same transaction (if it still exists and is not archived). The three steps are those of `izmeni`, but step 3
  decides again under the lock (approved in the meantime = copy) and **never renders under the lock**: content or preamble
  changed during the render is 409 `Varijanta ili preambula je u međuvremenu izmenjena; pokušaj ponovo.` and nothing is written.
- **Groups for Claude (`GrupaZadatakaService`):** `kreiraj(cmd, izvor, serija)` (also under Novica's groups; `izvor` and
  `serija` never change afterwards), `izmeniDelimicno(id, GrupaPatch)` (`null` deletes `opis`, `tezina`, `uputstvo`),
  `izmeniPolja` (tries the schema change first, `isprobaj`: if any variant, archived too, would lose an answer or an AKTIVNA would
  drop to NACRT, 409 `Izmena polja bi pogodila varijante: <ids ascending>.` and nothing is written), `premesti`, `obrisiPraznu`
  (409 `Briše se samo prazna grupa.`). Since 2026-11-04 the facade lets Claude change, move and delete Novica's groups too, when he asks. Those methods start with an empty persistence context (`zaboraviProcitano`: with
  open-in-view the facade already read the group in the same request). Two traps for new callers: `kreiraj(cmd, izvor, serija)`
  and `VarijantaService.obrisiSopstveniNacrt` do **not** clear it, so a facade must not read those groups or that variant
  earlier in the same request (or the lock and checks run on stale entities); and no clearing method (`izmeniDelimicno`,
  `izmeniPolja`, `premesti`, `obrisiPraznu`, `KopijaGrupeService.kopiraj`) may run inside an outer transaction, because the
  clear silently drops that transaction's unflushed changes. `KopijaGrupeService.kopiraj` (`kopiraj_grupu`) copies a
  subtree of the same subject as a root of `ciljNamena` or under `ciljRoditeljId` (that parent must be in the same subject and
  in `ciljNamena`, else 400 `Cilj kopije mora biti u istom predmetu i nameni.`), so PREDAVANJE <-> TEST works, in **one
  transaction** (a name clash halfway leaves no row and no file): same fields and option ids, non-archived variants become
  CLAUDE drafts of the series, an `OK` render is copied (new SVG media, same hash), not re-rendered.
- **Series (`serija`):** one label per request of Novica, written on everything Claude creates (groups, variants,
  presentations, slides, excluded topics). `SerijaService.serije(predmetId)` (`GET /banka/serije?predmetId=`, newest first,
  without `predmetId` 400 `Predmet je obavezan.`) and `poslednje(n)` (for `kontekst`). `SerijaService.ponisti(serija, potvrdi)`
  (`POST /banka/serije/{serija}/odbaci`, bank only) deletes the series' never-approved CLAUDE drafts, then its CLAUDE groups that
  are or become empty, each in its own transaction under that service's locks; everything else is listed as skipped with
  `Odobrena ili nije Klodov nacrt.` or `Grupa nije prazna.`; `potvrdi=false` computes the same outcome without locks or writes.
  MCP `ponisti_seriju` (`McpBanka.ponistiSeriju`) joins it with `PrezentacijaService.ponistiSeriju` into one `PonistavanjeInfo`.
  **No slide outside the series is ever deleted:** a never-run presentation of the series goes whole only while every slide in
  it belongs to the series; one with any other slide (Novica added or duplicated it in the UI, or another series added it)
  stays, is skipped with `Prezentacija ima Novicine slajdove.`, and only the series' slides in it go. A run presentation of the
  series is skipped whole (`Prezentacija je izvođena.`, or `Prezentacija se upravo izvodi.` while a run is active); the
  series' slides in other presentations go one by one and are renumbered, except while that presentation is being run
  (skipped, `Prezentacija se upravo izvodi.`). `potvrdi=false` applies the same rules without locks or writes. `GET /banka/pretraga` takes `izvor` and `serija` (bad
  `serija` 400); tree nodes carry `izvor` and `brojClaudeNacrta`, groups and variants `serija`, variants `ikadOdobrena` and
  `zamenjuje`.
- **Excluded topics (`iskljucene_teme`, `IskljuceneTemeService`):** a topic with a group excludes that group and its whole
  subtree (`GrupaCvor`/`GrupaDetails.iskljucena`, `iskljucenjeId` = topic of the nearest such node, own before ancestor); a topic
  without a group only describes something Claude must not create. `GET|POST /predmeti/{id}/iskljucene-teme`, `DELETE
  /iskljucene-teme/{id}`. At most one topic per group (DB `UNIQUE(predmet_id, grupa_id)`, 409 `Ova grupa je već isključena.`)
  and one group-less topic per normalized description (strip, spaces collapsed, case-insensitive; checked under the subject
  lock, 409 `Ova tema je već isključena.`), so a repeated `iskljuci_temu` is 409, never a second row. Deleting a group keeps its
  topic without a group (FK `SET NULL`).
- **Presentations for Claude (`PrezentacijaService`):** `kreiraj(cmd, serija)`, `dodajSlajdIzSerije` (types only from
  `McpPrezentacije.DOZVOLJENI_TIPOVI` = INFO, PITANJE, else 400 `Klod u ovoj verziji dodaje samo INFO i PITANJE slajdove.`;
  under the presentation lock 409 `Prezentacija se upravo izvodi; izmene posle časa.` while a run is active), `ponistiSeriju`,
  and `slajd(id)` behind the new **`GET /slajdovi/{id}`** (full `SlajdDetails` with strokes, 404 `Slajd nije pronađen.`; the
  front uses it from A2; the MCP `slajd` tool strips the strokes). Duplicating a slide or presentation does not copy the series
  (the copy is Novica's). Homework texts as a source: `DomaciService.tekstoviPredmeta` (`DomaciTekst`, newest first).
- **Markdown images only from GFS:** an image in INFO `sadrzaj`, PITANJE text or an option text may only target
  `api/public/mediji/<uuid>` of an existing medium of kind `SLIKA` (`SlajdPP.slikeSlajda`/`slikeIzMarkdowna`: inline and
  reference images and their definitions; `PrezentacijaService` checks existence and kind in one query), else 400 `Slika u
  tekstu mora biti otpremljena u GFS.`. Applies to REST (`PUT /slajdovi/{id}`, `POST /prezentacije/{id}/slajdovi`, import) and
  MCP alike; the front drops any other image and its CSP allows `img-src 'self' data: blob:`.
- **Upload (`McpUploadRest`):** files never go through tool arguments; the wrapper script `gfs-mcp-upload` posts multipart
  `fajl` + `serija` to `POST /mcp/prilozi` (task attachments: PNG/JPEG -> `PRILOG_SLIKA`, PDF -> `PRILOG_PDF`) or
  `POST /mcp/slike` (slide images, `SLIKA`), behind the same key filter, -> 201 `{medijId, vrsta, mime, velicina}`. Type by magic
  bytes (declared MIME and name are ignored), <= 10 MB, budget charged before the write, bad `serija` 400 before the file is read.
- **Schema (`V12__mcp_banka.sql`; the number is provisional, see "Database"):** `grupe_zadataka.izvor` (`varchar(20) NOT NULL
  DEFAULT 'RUCNO'`) and `serija`; `varijante.ikad_odobrena` (`tinyint(1) NOT NULL DEFAULT 0`, set to 1 for rows already AKTIVNA or
  ARHIVIRANA), `zamenjuje_id` (FK to `varijante`, `ON DELETE SET NULL`) and `serija`; `prezentacije.serija`, `slajdovi.serija`
  (every `serija` nullable `varchar(60)` with an index); table `iskljucene_teme` (`predmet_id` FK cascade, `opis` <= 300,
  `grupa_id` FK `SET NULL`, `izvor`, `serija`, `kreirano`). Additive with defaults in the DDL, so the previous image starts and
  writes over it (`flyway-provera.sh` scenario `rollback`).
- **Tests:** `McpTestKlijent` (JSON-RPC over MockMvc with the synthetic key `gfs_TEST000...`: `initialize`, `alati`, `pozovi`,
  raw `posalji`; static readers of text, JSON, `isError`, images) and `McpDbTestOsnova` (`@SpringBootTest` without
  `@Transactional`, `@MockitoBean LatexRender`, MockMvc without printing (it would print the header on a failure), JDBC cleanup
  of everything belonging to the subjects from `noviPredmet`). On MySQL: `McpOmotacDbTest`, `KontekstAlatiDbTest`,
  `BankaAlatiCitanjeDbTest`, `BankaAlatiGrupeDbTest`, `VarijanteAlatiDbTest`, `PrezentacijaAlatiDbTest`, `McpUploadDbTest`,
  `McpAlatiTest`, `McpDnevnikDbTest` (log without secrets), `McpKrajNaKrajDbTest` (`initialize` with "č", `tools/list` =
  `McpAlatiTest.OCEKIVANO`, then `kontekst` -> `napravi_grupu` -> `napravi_varijantu` -> `izmeni_varijantu` on Novica's variant
  (copy) -> `ponisti_seriju` -> `pretraga_banke` by series), `McpIskljucenIT` (no keys: 404 even with a once valid key) and
  `McpRuteIT` (real Tomcat: no route answers 200 without a key, also `/mcp/`, `/mcp;x=1`, `/%6Dcp`, `//mcp`, `/MCP`). Without a DB:
  `McpKljucFilterTest`, `McpKljuceviTest`, `McpPatchTest`, `McpBudzetTest`, `McpGreskeTest`, `McpOpsegTest`, `McpFasadeTest`,
  `McpKonfigTest`, `McpUkljucenjeTest`, `McpLinkoviTest`, `McpSlikaTest`, `PrezentacijaPregledTest`, `VodicTest`. The domain parts
  have their own tests: `V12MigracijaDbTest`, `BankaIzvorDbTest`, `VarijantaServiceMcpDbTest` (copy, 409 without a render under
  the lock), `GrupaZadatakaMcpDbTest`, `KopijaGrupeDbTest`, `SerijaServiceDbTest`/`SerijaServiceTest`, `IskljuceneTemeDbTest`,
  `PrezentacijaServiceMcpDbTest`, `PrezentacijaSlikeDbTest`, `SlajdPPMarkdownTest`, `DomaciTekstoviDbTest` and the
  `@WebMvcTest`s `IskljuceneTemeRestTest`, `SerijaRestTest`, `SlajdRestTest`; `IstiZahtev` runs several service calls on one
  `EntityManager`, like open-in-view in a facade's request. Parallel
  worktrees each use their own database on the throwaway MySQL (e.g. `gftest_mcp`) and their own `DB_PREFIX`/`APP_PORT` for
  `flyway-provera.sh`, so they never drop each other's data.

## Prijava (teacher login, student account without a password, Moodle LTI)

Spec: `docs/superpowers/specs/2026-10-19-prijava-design.md` in the wrapper repo `Novke/GFS-deploy`. The migration is
`V14__prijava.sql` (it only creates tables, all idempotent). Code lives in `security/`, `service|rest|dto|entity|repository/prijava/`, `.../lti/`,
`service/mejl/` and `config/{NastavnikSvojstva,OtvorenEntityManagerConfig}`.

- **Access classes:** `security/PristupMatrica` is the single source of truth: `ANONIMNO`, `STUDENT` and `MCP` are listed,
  **everything else is ADMIN** (a forgotten endpoint is locked, not open). `SecurityConfig` builds the chain rules from it
  (STATELESS, no `HttpSession`, no CSRF token: `ProveraPoreklaFilter` checks `Sec-Fetch-Site`/`Origin` against `gfs.front.url`
  on POST/PUT/PATCH/DELETE; the LTI login and launch are the only exemptions). `PristupMatricaTest` compares every real
  endpoint (including `RouterFunction` routes and the two WebSockets) with the snapshot `src/test/resources/pristup-matrica.txt`:
  **a new endpoint must be added to the snapshot** (the test writes the sorted proposal to `target/pristup-matrica.predlog.txt`;
  rows are sorted by pattern, then method). Nothing teacher-only may live under `/public/**`.
- **Cookies** (`security/Kolacici`; value = 32 chars from `TokenGenerator`, the DB holds only `TokenHash.od(token)`; `HttpOnly; Path=/`,
  `Secure` when `request.isSecure()`): `gfs_nastavnik` `Lax` 90 days, `gfs_student` `Lax` 365 days for a code (`KOD`) device and
  `gfs.nalog.lti-trajanje` (default `PT12H`) for an `LTI` device, `__Host-gfs_lti` `None` (always `Secure`) 600 s, `__Host-gfs_lti_par`
  `Lax` 1800 s (`__Host-` names are always `Secure; Path=/` without `Domain`, also on delete, so a sibling `*.trif.rs` host cannot
  plant a pairing token; the `Secure` rule is in `Kolacici.dodaj`). `GfsAutentikacijaFilter` tries **every** value of a cookie name (a sibling `*.trif.rs` host can
  plant a second one) and the teacher wins over the student. Sessions and devices are extended at most once per 10 minutes; the renewed `gfs_student` cookie gets the lifetime of the device's
  own `nacin` (`StudentskaPrijava.trajanje`, **sliding**: LTI = 12 h from the last use, so a school day of activity keeps it alive and a
  lab PC left overnight is logged out; the Moodle launch is one click away; KOD = 365 days, the student's own phone). The filter does
  not write or delete cookies on `GET|HEAD /public/mediji/**` (publicly cacheable responses must not carry `Set-Cookie`; the cookie is
  renewed or deleted on the next ordinary request).
- **Teacher:** `AuthRest` (`POST /auth/prijava`, `GET /auth/ja`, `POST /auth/odjava`, `GET /auth/sesije`, `DELETE /auth/sesije/{id}`,
  `POST /auth/sesije/odjavi-sve`), user and bcrypt hash from `GFS_NASTAVNIK_KORISNIK` / `GFS_NASTAVNIK_LOZINKA_BCRYPT` (empty =
  login not configured, 503-style message; a non-bcrypt value fails the start), `GFS_NASTAVNIK_MEJL` = address for notification mail.
  10 failed attempts per 15 minutes per IP lock that IP for 15 minutes (`pokusaji`). A login from a browser that already holds a valid teacher session revokes that old session after the new one is created (no orphan sessions; a failed login revokes nothing). IP comes from Tomcat's `RemoteIpValve`, not from headers.
- **`IdentitetStudenta` seam is live** (`security/`; interface, `NemaIdentiteta` and `IdentitetAutoKonfig` come from the Zadatak slide,
  see "Zadatak slide"): `NalogIdentitet` (`@Component`, `@Primary`) replaces `NemaIdentiteta`, which the auto-configuration
  (`@ConditionalOnMissingBean`) then never creates, so the context has exactly one `IdentitetStudenta` (`NalogIdentitetIT`). It gives
  the student of a valid `gfs_student` device and `dostupno()` is true, so "Boduje se" works: the teacher starts a scored run, the join
  `POST /public/uzivo/{kod}/prijava` takes the student from the cookie (typed name ignored), the same student on a second phone is the
  same participant, and without a valid cookie a scored run is 403 `Potrebna je prijava studenta.` (unscored runs need no login;
  `BodovanoUzivoIT`). The teacher never counts as a student (403 there even with a student cookie). **BE-8 is still not in the
  code:** a scored run records no attendance or task activities on the lecture.
- **Student account** (`/public/nalog/*`, anonymous or STUDENT; `kod` and `prijava` answer 409 `Odjavi se kao nastavnik.` when the request carries a valid
  teacher session, because the teacher wins in `GfsAutentikacijaFilter` and a student login would end in a 403 loop; checked before any cost): `KodServis` (code = 6 digits from `SecureRandom`, 10 min, single
  use, 5 wrong entries kill it, a new code voids the old ones; DB keeps `SHA-256(salt + code)`), `StudentskaPrijava` (devices),
  `MaskaMejla` (real mask, or a deterministic fake mask from an HMAC for unknown index / student without mail),
  `PokusajiServis` (counters in table `pokusaji`, survive a restart), `KljuceviAplikacije` (HMAC keys in `kljucevi_aplikacije`,
  created on first use). Limits: send 3/h per student (also per unknown index) and 50/h per IP (a classroom behind one NAT address), wrong code 20/h per IP, "Ne stiže
  mi kod" 1/h per index and 10/h per IP, card code 20/h in total, teacher mail 1/h per (kind, index) and 20/h in total,
  `PREVISE_KODOVA` at most 1 per 24 h per student. Over a limit: 429 `Previše pokušaja. Pokušaj ponovo kasnije.`.
  - **The answer must not reveal whether an account exists:** same body for a student, a student without mail and an unknown
    index; the index is normalized and must match `^[A-Z0-9/.-]{1,30}$` **before** any lookup, and is then compared byte-exact in
    Java (the `utf8mb4_0900_ai_ci` collation equates accents and full-width letters, which would give a variant of a real index
    a real mask and a shared counter). Anything off the whitelist behaves like an unknown index. Counter keys for an index are
    HMACs (`i:<hmac>`; mail counters `<KIND>:i:<hmac>`), never a bare SHA-256 or the plain index.
  - **Latency floor** (`gfs.nalog.minimalno-trajanje-ms`, default 200 ms, 0 in tests; monotonic clock): `posalji`, `proveri` and
    "Ne stiže mi kod" never answer faster, so a few extra writes for a real student do not show in the response time. Exceptions
    (they say nothing about the index): 503 (mail not configured) and 429 per IP return at once. The wait happens **outside any
    transaction**, and the public-path methods of `KodServis` and `ObavestenjeServis.neStizeKod` have no `@Transactional`: every DB step is its own short transaction (`READ COMMITTED`).
  - **OSIV is off for `/public/nalog/**` and `/public/lti/**`** (`OtvorenEntityManagerConfig`, `spring.jpa.open-in-view=false`
    replaced by an interceptor for all other paths): the floor would otherwise hold a pooled connection (Hikari 10) per anonymous
    request. Services for these paths return DTOs built inside their own transaction.
  - **Concurrency:** requests for the same index are serialized by a MySQL named lock on the transaction's own connection
    (`GET_LOCK('gfs-kod:<hmac>')` for sending, `gfs-pomoc:<hmac>` for "Ne stiže mi kod", released in `afterCompletion`; the real lock name is
    prefixed with the schema, `gf:gfs-kod:...`, because MySQL user locks are server-global and prod `gf` and `gf_staging` share
    `shared-mysql`: `KodServis.imeBrave` / `ImenaBrava`, schema from `SELECT DATABASE()` or `gfs.prijava.brava-prefiks`, shortened
    to fit MySQL's 64 characters), then the
    student row (`SELECT ... FOR UPDATE`). **Lock order: index lock (pomoc/kod) -> student row -> mail lock `gfs-mejl-nastavniku`**
    (the global 20/h mail counter is checked and written under it). Wait times: `KodServis.CEKANJE_BRAVE_S` 2 s (the wait holds a pooled connection, Hikari default 10; both index locks use it, a timeout is the existing 429 / silent skip) and
    `ObavestenjeServis.CEKANJE_BRAVE_MEJL_S` 5 s (volatile fields with package-private setters for tests, see `PristupBravama`);
    `previseKodova` holds the student row, so it waits for the mail lock at most 1 s; if the lock is not obtained in that time the teacher mail for that `PREVISE_KODOVA` is skipped (the notice stays) and, because of the 24 h rule, it is not retried.
  - **Mail** (`service/mejl/`): `MejlServis` (`SmtpMejlServis`, `LazniMejlServis` in tests) publishes a `MejlPoruka` event; `MejlPosleCommita`
    sends it **after commit, asynchronously** (`mejlIzvrsilac`, 2 threads, queue 200, drops with a log when full; 3 attempts,
    pauses `gfs.mail.pauze-ms`). SMTP is configured by `GFS_MAIL_HOST/PORT/USER/PASSWORD/STARTTLS/FROM`; empty host or from =
    sending off, and `POST /public/nalog/kod` is 503 `Slanje koda trenutno nije moguće. Javi se nastavniku.` for every index.
    Mail bodies and logs never carry a code, address or name.
- **Notifications** (`ObavestenjeServis`, `ObavestenjeRest` `/obavestenja`, ADMIN): `NE_STIZE_KOD` (public `POST /public/nalog/pomoc`, 1/h per
  index, silent when limited; `podaci` = typed normalized index, `imaMejl`, `ip`, `uredjaj` `ZAPAMCEN|NEPOZNAT`) and `PREVISE_KODOVA`.
  `KodServis.posalji` only publishes `DostignutLimitKodova(studentId, ip)` when the per-index limit is hit for a real student;
  `ObavestenjeServis.naDostignutLimitKodova` handles it `AFTER_COMMIT` + `@Async("obavestenjaIzvrsilac")` (2 threads, queue 100,
  drops with a log when full; `ObavestenjaConfig`), so the 429 does no extra DB work for a real student. Teacher mail
  (`GFS_NASTAVNIK_MEJL`): fixed subjects, no name; **text typed into the public form never goes into the mail**: a known student
  gets the stored index and the card link `studenti/<id>`, an unknown index gets the fixed sentence `NEPOZNAT_INDEKS_TELO`. The
  global 20/h cap can be used up by "Ne stiže mi kod" for unknown indexes from two IPs (accepted: the in-app notification stays).
- **Teacher card "Nalog"** (`StudentNalogRest` `/studenti/{id}/nalog`, `StudentNalogServis`; the student is chosen by id, so the public index
  whitelist does not apply, and an unknown id is 404 `Ne postoji.`): `GET` (`imaMejl`, valid devices, `moodle {povezan, poslednjiUlaz}`,
  `poslednjaPrijava` = last use of any device incl. revoked), `POST posalji-kod` (204; `KodServis.posaljiOdNastavnika`: no per-student limit, 20/h
  in total, 409 `Student nema mejl.`, 503 without SMTP; it **must not run inside an outer transaction** (`Propagation.NEVER`),
  publishes no `DostignutLimitKodova`, and calls `ObavestenjeServis.resiZaStudenta` **last**, after the send committed, because that bulk
  update uses `clearAutomatically`; a failure of the resolving is only logged), `POST opozovi-uredjaje` (`{"opozvano": n}`), `DELETE moodle` (deletes the
  student's `spoljni_identiteti` and revokes their `LTI` devices, so a wrongly linked Moodle account does not stay signed in as them; `KOD`
  devices stay). A student whose index is off the whitelist cannot sign in with a code at all: the card logs a warning.
- **Cleanup** (`CiscenjePrijave`, `@Scheduled(cron = "${gfs.prijava.ciscenje.cron:0 7 * * * *}")` (hourly at :07; `-` disables it, the test properties do, and `CiscenjePrijaveIT` calls `ocisti()` directly), batches of 5000): `pokusaji` > 2 days, `kodovi_za_prijavu` > 1 day, `lti_stanja`
  and `lti_povezivanja` expired (or the pairing used) > 1 hour ago (each `GET /public/lti/prijava` writes a state row and has no app
  rate limit), expired or revoked `nastavnicke_sesije` / `studentski_uredjaji` > 30 days, resolved `obavestenja` > 180 days (open ones never).
  The cleanup no longer deletes practice attempts (`vezbanja`), untouched ones included ("Podaci o učenju"). The 1/h
  teacher-mail rule reads `MEJL_NASTAVNIKU*` rows and the 1/24 h `PREVISE_KODOVA` rule reads resolved notifications, both survive far longer than their windows.
- **Moodle LTI 1.3** (`service/lti/`, `rest/lti/`, `/public/lti/*`; teacher API `GET|POST|PUT|DELETE /lti/registracije`, `GET /lti/registracije/vrednosti`):
  - `GET|POST /public/lti/prijava` (OIDC login initiation, ANONIMNO) answers **302** to the platform's auth URL (or to `/nalog/moodle?greska=<kod>`);
    `POST /public/lti/start` (launch, form `id_token` + `state`) answers **303** to `/nalog` (linked student, new `LTI` device), `/nalog/moodle`
    (pairing needed, cookie `__Host-gfs_lti_par`), `/nalog/moodle?uloga=nastavnik` or `/nalog/moodle?greska=<kod>` (`nepoznata-registracija`, `istekla-sesija`,
    `bez-kolacica`, `neispravan-token`, `nepodrzana-poruka`); never a 500 for a bad request and never a sign-in without a link.
    `GET /public/lti/povezivanje` (ANONIMNO, read-only, needs `__Host-gfs_lti_par`: `{ime}` or 410) and `POST /public/lti/povezi` (STUDENT + `__Host-gfs_lti_par`: 204, 409
    `Ovaj Moodle nalog je već povezan sa drugim studentom. Javi se nastavniku.`, 410, 401). `GET /public/lti/jwks` serves the tool's public key.
  - **State and cookies:** `state` and `nonce` are two separate random values; the DB keeps `SHA-256(state)`, the plain nonce, `SHA-256(__Host-gfs_lti)` and the
    registration, valid 10 minutes. The launch consumes the state **atomically and first** (conditional `UPDATE`), so it is single-use even when the launch then
    fails. `__Host-gfs_lti` (`SameSite=None; Secure; HttpOnly; Path=/`, no `Domain`, as the `__Host-` prefix requires; 600 s) binds the browser; without it the launch is `bez-kolacica` (a browser that blocks third-party cookies gets a
    clear message with a link to `/nalog`). `__Host-gfs_lti_par` (`Lax`, 1800 s, `Secure` always) carries the pairing token (hash in `lti_povezivanja`, the Moodle display name for the screen, with control, format/bidi, separator, private-use and unassigned characters removed and whitespace collapsed).
  - **Token checks** (`LtiProvera`): RS256 only, `iss`, `aud` (+ `azp` rules), `exp` and `iat` required (60 s leeway), `nonce`, `deployment_id`, `sub` (must be a JSON string, 1-255 chars; checked on the raw claims too), message type
    `LtiResourceLinkRequest`, version `1.3.0`; roles: Instructor/Administrator -> teacher message (no cookie), Learner -> student flow, anything else `nepodrzana-poruka`.
  - **JWKS fetch** (`LtiDohvatKljuceva`): https only (http and loopback only with `gfs.lti.dozvoli-http=true`, forbidden with profile `server`), connect 3 s / read 5 s,
    body <= 64 KB, **no redirects**, every resolved address checked against blocked ranges (loopback, link-local incl. 169.254.169.254, RFC1918, CGNAT/tailnet, ULA,
    multicast, NAT64 ...), cache 5 minutes per URL, refresh on unknown `kid` rate-limited. The tool's own key is `lti_kljucevi` (`LtiKljucServis`).
  - **CORS exemption:** a launch is a cross-site `form_post` carrying `Origin: https://moodle...`, which the chain's `CorsFilter` and the MVC CORS mapping
    (`gfs.front.url` only) would reject with 403. `CorsConfig.bezLti` returns no CORS configuration for `ProveraPoreklaFilter.LTI_IZUZECI` (login and launch only), in the chain
    and in MVC; every other path is unchanged. The two are protected by `state`, `nonce` and `__Host-gfs_lti` instead of an origin check.
- **Index in three parts: (index, year)** (branch `feature/prijava-indeks-mejl`, `V16__indeks_telefon_kod.sql`): an index number repeats every
  generation, so a student is the pair (canonical index, `studenti.godina`) and is **never** "the newest generation". study programmes are the enum
  `utility/Smer` (`GEODEZIJA("GD", "Geodezija")`, the only one for now; a new programme = a new constant here plus the same row in the front
  `SMEROVI` in `shared/util/indeks.ts`; no DB table, the programme lives only inside the index; the forms show `GD` locked, no picker).
  `utility/IndeksUtil`: `kanonski(indeks, godina)` =
  normalized, a `/YYYY` suffix equal to `godina` stripped, leading zeros of the number dropped (`gd 05/2026` + 2026 -> `GD5`),
  `jeJavniOblik` = a `Smer` code + 1-3 digits. The public requests `KodCmd`, `PrijavaKodomCmd`, `PomocCmd` carry `{indeks, godina}` (`godina`
  2000-2100, else 400 `Godina upisa nije ispravna.`); `KodServis` finds the student with `StudentRepository.findAllPoIndeksuIGodini`
  (canonical compare in Java) for sending a code, signing in with a code, "Ne stiže mi kod" and the Moodle pairing (which signs in with a
  code). A new-form index that is not `jeJavniOblik` behaves like an unknown index (same answer). Counters, locks and the fake mask are
  keyed by the identity `index/year`. **PRIVREMENO (remove after the first prod release of this branch plus one week, when no cached SPA
  sends the old body):** a request without `godina` is the old single-field form: a `/YYYY` suffix is the year (`IndeksUtil.razdvoji`),
  without one the old behaviour stays (newest generation, `findAllPoNormalizovanomIndeksu`); marked `PRIVREMENO` in `IndeksUtil`,
  `KodServis`, `StudentRepository` and the three DTOs' legacy constructors.
- **Dictated code (plan C):** `POST /studenti/{id}/nalog/kod-za-diktiranje` (ADMIN, in the access snapshot, never under `/public/**`) returns
  `KodZaDiktiranjeInfo {kod, istice, indeks, godina, upozorenje}` once with `Cache-Control: no-store`, sends no mail, works for a student
  without mail and without SMTP, 60/h in total (`VrstaPokusaja.KOD_DIKTIRAN`, 429), 404 for an unknown id. Same table, hash, 10 minutes,
  5 wrong tries and single use as the mail code; column `kodovi_za_prijavu.nacin` (`NacinKoda` `MEJL`|`NASTAVNIK`, V16, default `MEJL`).
  **Relation to the mail code:** a new code voids only active codes of the **same** `nacin`, so "Pošalji ponovo" on the phone never kills a
  code the teacher just dictated (and a new dictated code does not kill the mailed one); a sign-in checks every active code of the student,
  marks the hit one used and voids all others; a wrong entry counts against every active code. Issuing resolves the student's open
  notifications (`StudentNalogServis.kodZaDiktiranje`, `Propagation.NEVER`, resolving last) and is logged with the student id only, never the code.
  `upozorenje` is set when the stored index is not `GD` + 1-3 digits (the student could not type it into the form).
- **Mail look** (`service/mejl/MejlPoruke`, `MejlSablon`, `SmtpMejlServis`): `multipart/alternative` (plain text first, then simple inline-styled
  HTML in a 480 px table), `From` with the display name `gfs.mail.ime` (default `GFS · Građevinski fakultet Subotica`) and `GFS_MAIL_FROM`, `Date`
  from the `Clock`, `Message-ID` `<uuid@host-of-the-first-https-front-url>`, **no `Reply-To`** (a different freemail Reply-To scores as spam, and
  replies to the sending address are fine). Subject `Kod za prijavu u GFS` (constant, never the code: it would show on a lock screen). The
  code mail greets the student by first name (control characters removed, 40 chars max, HTML-escaped), shows the code large, the validity,
  why the mail came (form or teacher) and what to do if it was not requested, plus the faculty signature; the logo is a **hosted** https
  image (`<front>/assets/images/mejl-logo.png`, 66x96, alt `GFS`; no image when the front URL is not https). Teacher notification mails
  keep their text and get the same HTML frame.
- **Logs:** IP and ids only; never a name, mail address, code, token, password or LTI claim value; an index only as the first 8 hex of its SHA-256 (`KodServis.trag`).
- **Tests:** database `gftest_prijava` on the throwaway MySQL (3307): `SPRING_DATASOURCE_URL=jdbc:mysql://localhost:3307/gftest_prijava ./mvnw -B package`.
  Tests of the security chain use `@SpringBootTest @AutoConfigureMockMvc` with the real filters (`PrijavaTestUtil.kaoNastavnik(...)` gives a teacher cookie plus the
  `Origin` header); **business-logic ITs that are not about access use `@AutoConfigureMockMvc(addFilters = false)`** (the existing service ITs). Helpers in
  `service/prijava` tests: `LazniMejlServis` (fake mail), `PrijavaSatConfig`/`PomerljivSat` (movable `Clock`), `TestStudenti` (invented students; `obrisi()` deletes
  `pokusaji` **only by the student-id key**, so tests that create HMAC-keyed rows track and delete their own keys), `PristupBravama` (lock names and wait times).
  `scripts/flyway-provera.sh` uses `${DB_PREFIX}<scenario>` databases: on a shared box run it with `DB_PREFIX=fw_prijava_` and `APP_PORT=18092`.

### Mejl dobrodošlice (one-time login link)

Branch `feature/mejl-dobrodoslice` (plan `T32`; spec `docs/superpowers/specs/2026-12-16-mejl-dobrodoslice-design.md` in the deploy repo). The teacher
sends a student (e.g. one who joins the group late) a mail whose button signs the device in, no password.
- **Table `pozivi_studenata` (V36):** `student_id` (FK cascade), `token_hes` (SHA-256 of the 32-char `TokenGenerator` token, unique), `kreiran`,
  `istice` (7 days), `iskoriscen`, `ponisten`. `DobrodosliceServis.posalji` (via `StudentNalogServis.posaljiDobrodoslicu`, `Propagation.NEVER`, 404
  first): 503 `Slanje mejla trenutno ne radi.`, 429 when the **shared** bucket `KOD_SA_KARTICE` ("Pošalji kod", 20/h in total) is full, then under
  the locked student row 409 `Student nema mejl.`, voids the student's active invitations, stores only the hash and publishes the mail
  (`MejlPoruke.dobrodoslica`, after commit). Returns `DobrodoslicaInfo {mejl (mask), istice}`, never the link.
- **Link** `<first https gfs.front.url, else first entry>/student/dobrodoslica#<token>` (`MejlPoruke.linkDobrodoslice`): the token is in the
  fragment (no server log, no `Referer`); the front page consumes it only on the button, so mail scanners that open links spend nothing.
- **Mail** (`MejlSablon.Sadrzaj` has an optional `Dugme`; the only link the template ever renders): subjects of the student's groups
  (`KontekstStudenta.predmeti`, the account's tab Predmeti), validity date, where the materials are, how to sign in later (`smer GD, broj N i
  godinu Y` from the canonical index, or a general sentence when the index is not `jeJavniOblik`), home-screen tip. Subject `Dobrodošlica u GFS`.
- **`POST /public/nalog/poziv {token}`** (ANONIMNO, origin check applies, not on the RACUNAR list): 409 `Odjavi se kao nastavnik.` with a teacher
  session (token untouched), 429 after 20 failures per IP and hour (bucket `KOD_GRESKA_IP`, shared with wrong codes, checked before the token), then
  one `READ COMMITTED` transaction under the locked invitation row: unknown, malformed, expired, used or voided are all 410
  `Link je istekao ili je već iskorišćen.` (and counted), else `iskoriscen` is set; the controller logs out this browser's previous device and signs
  in with `NacinPrijave.KOD` (365 days). No new enum values in `VrstaPokusaja`, `NacinPrijave` or `NacinKoda` (an older image reads every row).
- `POST /studenti/{id}/nalog/dobrodoslica` (ADMIN) returns 200 `{mejl, istice}`; MCP `nalog_studenta` radnja `POSALJI_DOBRODOSLICU` (card) returns
  `{poslato, mejl, istice}`; `DobrodosliceServis` is a forbidden class for MCP (`McpOpsegTest`). `CiscenjePrijave` deletes invitations expired or
  used more than 30 days ago. Logs: ids and IP only, never the token, link, address or name.
- **Tests:** `PozivStudentaRepositoryIT`, `DobrodosliceServisIT` (limits, voiding, one use, parallel clicks), `DobrodoslicaRestIT` (whole chain:
  cookie, 409 teacher, 410, origin), `MejlPorukeTest` (exact text), `CiscenjePrijaveIT`, `McpStudentiNalogTest`, `StudentiAlatiDbTest`, access snapshot.

### Vokativ imena (pozdrav studentu)

Same branch, spec section "Vokativ imena". `studenti.vokativ` (V37, nullable `varchar(40)`): "Ivane", "Savo"; `ime` stays required.
`Student.vokativIliIme()` (vocative when not blank, else `ime`) is the only greeting source: code mail (`KodServis`), cancelled/held class
(`MejlObavestavanjeStudenata`), file mail (`MejlFajlova`), welcome (`DobrodosliceServis`), and `StudentJaInfo.vokativ` (last field, resolved, never
null) for "Zdravo, …!" on the account's Početna. `getVokativ()` stays raw (`null` = not set) in `StudentInfo`, the card `StudentPregledDetails`
(MapStruct by name), `StudentListItem` and the MCP `student` / `studenti` outputs. Input: optional `vokativ` on `CreateStudentCmd` and
`UpdateStudentCmd`, cleaned by `StudentService.vokativ` (`Normalizacija.ime`, no visible character = `null`, more than 40 = 400 `Vokativ može
imati najviše 40 znakova.`, checked in the service too because MCP skips bean validation). In `PUT /studenti/{id}` it behaves like `stariji`,
not like the other optional fields: a missing field keeps it (an older front), an empty string clears it. The public `/upis` does not ask for
it. MCP `dodaj_studenta` / `izmeni_studenta` take `vokativ` (empty clears); the tool and the `nastava` guide tell Claude to always estimate it and
to ask Novica when unsure; existing students get one only through `izmeni_studenta` with his confirmation.

## Čekiranje (student check-in by QR, studentski deo faza 1)

Spec `docs/superpowers/specs/2026-10-28-studentski-portal-design.md` (deploy repo), section 4; plan next to it. Packages `entity|repository|service|rest|dto/cas`.
- **Tables (V17):** `cekiranja` (one row per lecture and student, `vreme` = first scan, never changed; `uredjaj_hash` = SHA-256 of cookie
  `gfs_uredjaj`), `cekiranja_na_cekanju` (one-time key of a student who scanned before logging in: SHA-256 only, 15 min, `iskorisceno`,
  `uredjaj_hash` of the scanning phone),
  `predavanja.cekiranje_tajna` (32 chars from `TokenGenerator`, `@JsonIgnore`, never leaves the server) and `cekiranje_tajna_od`.
- **Token (`CekiranjeToken`, pure static logic):** `<predavanjeId>.<h>`, `h` = first 22 chars of `base64url(HMAC-SHA256(tajna, id + ":" + w))`,
  `w = floor(epochSeconds / 10)`; windows `w`, `w-1`, `w-2` are accepted (20-30 s), compared with `MessageDigest.isEqual`. The secret is created by
  the teacher view (`GET /predavanja/{id}/cekiranje`) with a compare-and-set update (`PredavanjeRepository.postaviTajnu`), renewed when older than
  5 h, and cleared by `zavrsiPredavanje`.
- **`CekiranjeService`** (`READ_COMMITTED`): `skeniraj(token, studentId?, uredjajHash)` (logged in: check-in + class state; anonymous: a key),
  `potvrdi(kljuc, studentId, uredjajHash)` (consumes the key under `findByKljucHashForUpdate`, **only from the phone that scanned** (same
  `gfs_uredjaj` hash, else 410 and the key stays), so a key posted to a group chat checks nobody in; the check-in gets the scan time and the scan
  device; a new anonymous scan from the same phone deletes that phone's unused keys for the lecture, one pending key per phone), `stanje(studentId)`
  (latest check-in of the last 5 h, finished lecture or not; the newest active run of a live lecture the student was not expelled from),
  `zaNastavnika(predavanjeId)` (token, window end, list with "kasnio" > 15 min after the first check-in and "isti telefon kao"). Group rule:
  `Utility.smeNaNastavuGrupe`; a lecture without a group admits nobody. A check-in adds `PRISUSTVO` only when the student has no activity on the
  lecture (raise, never lower) and bumps `posecenost`.
- **Lock order:** check-in and every manual activity change in `PredavanjeService` (`dodajPrisutnog`, `skloniPrisutnog`, `dodajZadatak`,
  `skloniZadatak`, `dodajZadatakSaZvezdicom`, `updateAktivnostNapomenu`, `zavrsiPredavanje`, and `updatePredavanje`, `updatePosecenost`, `obrisi`,
  because Hibernate writes the whole row and a stale entity would reopen a finished lecture or restore an old secret) lock the lecture row first; check-in **never** locks a run
  row. A manual add of a student who is already present returns the lecture unchanged (no more 400 "vec zabelezeno"); removing attendance deletes the
  check-in too (the phone stops following the class).
- **Uživo:** `UcesnikService.prijavi` gives a logged-in student 403 `Izbačen si iz ovog izvođenja.` when they have an expelled row in that run.
  **Every run with a lecture (scored or not; spec `2026-12-15-ekran-predavanja-design.md` in the deploy repo) admits only a logged-in student who is
  on class** (`UcesnikService.trazePrijavu`, `naCasu`): a guest is 403 `Potrebna je prijava studenta.` (`JavnoIzvodjenjeInfo.prijavaObavezna` is
  true, so the phone goes to the login), and a student without a check-in on that lecture in the last 5 h **and** without any activity on it (the
  teacher's manual "prisutan" writes an activity, not a check-in; a check-in always leaves an activity) is 403 `Prvo se čekiraj: skeniraj QR sa
  table.` (also for an existing participant); order: `Potrebna je prijava studenta.`, then expelled, then on class. Runs without a lecture are
  unchanged (guests with the code). Guest participants of lecture runs exist only from before this rule (tests create them with
  `gostIzRanije`); token bans of the lecture and the rank's guest merge stay for them. `NastavnickoStanje` ends with `brojOcekivanih`
  (non-expelled participants plus students on class who are neither participants nor expelled; without a lecture just the participants) and
  `brojCekiranih` (`null` without a lecture). `JavnoStanje` and every phone snapshot are unchanged.
- **REST:** `CasPublicRest` `/public/nalog/cas`: `POST skeniraj` ANONIMNO (409 `Odjavi se kao nastavnik.` with a teacher session), `POST potvrdi`
  and `GET ""` STUDENT; `skeniraj`/`potvrdi` set `gfs_uredjaj` (`Kolacici.UREDJAJ`, 365 days, `Lax`) when missing. `CekiranjeRest`
  `GET /predavanja/{id}/cekiranje` ADMIN. Messages: `QR je istekao. Skeniraj ponovo sa table.` (410), `Čekiranje za ovaj čas je završeno.` (410),
  `Nisi u grupi ovog predavanja. Javi se nastavniku.` (403), `Čekiranje je isteklo. Skeniraj QR ponovo.` (410). Cleanup: `CiscenjePrijave` deletes
  keys expired or used more than 1 h ago.
- **Lecture in progress (Početna/Čas on the phone, branch `feature/portal-pocetna`):** `CasStanje.uToku` (`CasUToku {predmet, tema}`, last field,
  no id) is filled only when the student is not on an unfinished lecture: the newest lecture of **today**, not finished, with a group that is the
  student's own or (older generation) one where the student already has an activity or a check-in on a lecture of the same subject and group
  (the timetable rule), and where the student is **not** checked in (`PredavanjeRepository.uTokuZaStudenta`). A finished check-in plus a new
  lecture of the group the same day gives both `predavanje` (finished) and `uToku`. The phone shows "Predavanje je u toku, skeniraj QR".
  `StudentJaInfo.waLink` (last field) carries the group's WhatsApp link (`GET /public/nalog/ja`, canonical only, `null` without one).
- **Tests:** `V17MigracijaDbTest`, `CekiranjeTokenTest`, `CekiranjeServiceDbTest` (incl. parallel double tap), `PredavanjeAktivnostiDbTest`
  (lock wait), `CekiranjeUzivoDbTest` (expelled, scored run, `brojOcekivanih`), `CasPublicRestIT` (whole chain, cookie, no secret in JSON); shared
  JDBC fixtures `service/cas/CasPodaci` (times always from Java, never MySQL `now()`).

## Lecture number (`Predavanje.rb`)

The number is per **group** (all subjects), because the unique key is `(rb, grupa_id)` (V1 `uk_predavanje_rb_grupa`).
- `POST /predavanja/start` gives `max(rb)` of the group + 1 (`PredavanjeService.sledeciRb`, `PredavanjeRepository.poslednjiRbGrupe`;
  1 for a group without lectures). The group row is locked first (`GrupaRepository.findByIdForUpdate`) and the method runs in
  READ COMMITTED, so two starts at once get N+1 and N+2 (in REPEATABLE READ the max would come from the snapshot before the lock).
  The dashboard suggestion (`PregledService`) uses the same rule.
- `PUT /predavanja/{id}` with a changed `rb`: 1-999 (`PredavanjeService.MAX_RB`, same as the front form), and a number another lecture of
  the same group already has is 400 `Grupa <naziv> već ima predavanje broj N. Izaberi drugi broj.` (a lecture without a group is not checked).
- Both save with `saveAndFlush`: a UNIQUE violation that slips past the check (a race) becomes the same 400, never a 500.
- Tests: `PredavanjeRedniBrojDbTest` (real MySQL: per-group numbering, duplicate 400, 4 parallel starts).

## Raspored i najava odsustva (timetable, absence announcements)

Spec `docs/superpowers/specs/2026-10-29-najava-odsustva-design.md` (deploy repo; decisions in section 11), plan next to it. Packages
`entity|repository|service|rest|dto/raspored`, plus `dto/pregled/{TerminKratkoInfo,RasporedTablaInfo}`.
- **Tables (V18):** `rasporedi` (period: `naziv`, `vazi_od`/`vazi_do`, `prag_najava` default 5; periods may overlap, old ones stay),
  `raspored_stavke` (predmet, grupa required, ISO weekday `dan` 1-7, `pocetak`/`kraj`; **no DB unique key**, the duplicate check (predmet, grupa,
  dan, pocetak) runs under the period row lock, so two lines can swap times in one `PUT`), `otkazani_termini` (`UNIQUE(stavka_id, datum)`,
  optional `napomena`), `najave_odsustva` (`UNIQUE(stavka_id, datum, student_id)`, optional `razlog` <= 200), all `ON DELETE CASCADE`;
  `obavestenja.kljuc` varchar(100) with a unique index (only `MNOGO_NAJAVA` sets it). **Termini (dates) are computed, never stored**
  (`service/raspored/Termini`, pure static functions); an announcement whose date stops being a termin after an edit simply stops showing, while a
  future cancellation that stops being a termin is deleted by the edit and counted (see `RasporedService`).
- **Who a line applies to: one query**, `RasporedStavkaRepository.parovi(stavkaId?, studentId?, od)`: students of the line's group plus older
  generations with an activity or a check-in on a lecture of the same predmet and grupa. Used by the student list, by every announce/withdraw check
  and for cancellation mail recipients.
- **`RasporedService`** (teacher): list, detail, create, `PUT` of the whole period with lines (a line with `id` keeps its row, announcements and
  cancellations while predmet and grupa stay the same; changing either deletes the line and creates a new one, so announcements never move to
  another group), delete (cascade; notifications stay). Validation messages are Serbian 400s ("Termin N: ..."). **Overlap rule:** a line with the same
  predmet, grupa, dan and pocetak in *another* period whose dates overlap in at least one such weekday is a 400 `Termin N već postoji u rasporedu
  „<naziv>“ (<od> – <do>): ...` (`RasporedStavkaRepository.uDrugimPeriodima`; checked on create and, after the ownership checks, on `PUT`; so
  "Kopiraj u novi" with overlapping dates fails; two simultaneous new periods are not locked against each other, one teacher). **Lost
  cancellations:** `StavkaInfo.otkazani` (last field) lists the line's cancellations from today on that are still termini, so the form can warn; a
  `PUT` deletes every cancellation from today on whose line is removed (or re-created for another predmet/grupa) or whose date is no longer a termin
  (other weekday, outside the new period) and returns their number in `RasporedDetails.izgubljenaOtkazivanja` (last field; 0 elsewhere), so a
  cancellation never silently comes back when the line is moved back.
- **`NajavaService`** (student; `READ_COMMITTED`): `naredni` = next 4 termini per applicable line (today's until it starts, Clock bean),
  `najavi` / `povuci` with lock order **line row (`findByIdForUpdate`) -> named MySQL lock of the teacher mail**: 404 `Taj čas nije u tvom
  rasporedu.` (not applicable, missing line, date not a termin, or a termin outside the student's next 4 = `Termini.naredni(..., NAREDNIH)`, so a
  student announces only what the card shows), 409 `Čas je već počeo.`, 409 `Ovaj čas je otkazan.`, 400 for a reason over 200.
  Repeated `najavi` only changes the reason; `povuci` without an announcement is not an error. The student comes only from `gfs_student`, never
  from the body; the answer (`StudentskiTermin`) never carries counts or other names.
- **Threshold notification:** when a *new* announcement makes the count **greater than** the period's `prag_najava`,
  `ObavestenjeServis.mnogoNajava` (`propagation = MANDATORY`, inside the line lock) creates one `MNOGO_NAJAVA` notification with
  `kljuc = MNOGO_NAJAVA:<stavkaId>:<datum>` (exists -> nothing, never a second one; the unique index is the backstop) and mails the teacher through
  the generalized `mejlNastavniku` (limits per kind+key 1/h and 20/h total). Mail text: subject, group, date, time, count, threshold and the
  relative link `raspored/termini?od=<datum>`; **never a reason or a student name**. Cancelling the termin resolves it (`resiZaTermin`).
- **`TerminService`** (teacher): `termini(od?, dana?)` (default today and 28 days, 1-120 else 400 `Neispravan parametar: dana.`) with names and
  reasons, `predavanjeId` (lecture of the same predmet, grupa and date) and `poceo`; `otkazi` / `vrati` lock the line row, 404 `Termin ne
  postoji.`, 409 `Termin je već počeo.`. `otkazi` / `vrati` are `NOT_SUPPORTED` and run the DB change in their own `TransactionTemplate`
  (`READ_COMMITTED`), then hand the mails over **after the commit**, so the answer carries exact numbers. A new cancellation mails every applicable
  student with an email through `ObavestavanjeStudenata` (subject `Nema časa: <predmet>, sreda 4. 11.`, the teacher's note in the body); a repeated
  cancel only updates the note (no mails); `vrati` of a cancelled termin mails `Čas se ipak održava: ...`, of a non-cancelled one does nothing.
  `TerminCmd.posaljiMejl` (`null` = true for an older client) lets the teacher skip the mails. `MejlObavestavanjeStudenata` sends **one mail per
  address** (lower-cased, trimmed) on its own executor **`mejlStudentimaIzvrsilac`** (1 thread, queue `gfs.mail.studenti.red`, default 500,
  `AbortPolicy`; each task runs `MejlPosleCommita.posaljiSaPokusajima`), so login codes on `mejlIzvrsilac` never wait behind a cancellation.
  `PromenaTerminaOdgovor` = `{termin, obavesteno, neposlato}`: `obavesteno` counts only mails actually queued, `neposlato` the recipients whose mail
  was rejected (queue full) or not attempted (SMTP not configured); the teacher sees both. Students who turned off "Javi mi mejlom kad je čas
  otkazan" (tab Ja, `podesavanja_studenta`) are dropped **before** the address dedupe, so both counts cover only students who would really get
  a mail (a shared address still gets one mail when only one of its students opted out); `posaljiMejl: false` sends nothing either way. Gmail SMTP allows about 500 mails a day (README).
- **`CiscenjeNajava`** (hourly at minute 17, `gfs.najave.ciscenje.cron`, `-` disables it as in tests): clears `najave_odsustva.razlog` (the row
  stays, so counts and history do not change) 30 days after the termin's date, in batches of 5000.
- **Dashboard:** `KontrolnaTablaInfo.raspored` (last field) = `{pokrivaDanas, naredni}` (termini today .. today + 6 with counts, cancellation and
  lecture id); `SledecePredavanjeInfo` ends with `termin` and `izvor` (`POSLEDNJE` | `RASPORED_DANAS` | `RASPORED_SLEDECI`): when a period covers
  today, the first of today's termini that is not cancelled, has no lecture and has not ended, else the first non-cancelled termin within 60 days,
  else the old heuristic; `rb` is the largest `rb` of that group + 1 (as `POST /predavanja/start`, see "Lecture number"). **Known limitation:** `Predavanje` has only a
  date (no start time), so with two blocks of the same predmet and grupa on one day, a lecture started for the first block also counts as the lecture
  of the second and the suggestion skips it.
- **REST:** `RasporedRest` `/rasporedi` (ADMIN): `GET`, `POST` (201), `GET|PUT|DELETE {id}`, `GET termini?od=&dana=`, `POST termini/otkazi`,
  `POST termini/vrati` (`{stavkaId, datum, napomena?, posaljiMejl?}` -> `{termin, obavesteno, neposlato}`). `CasoviPublicRest` `/public/nalog/casovi` (STUDENT): `GET`,
  `POST najavi`, `POST povuci` (`{stavkaId, datum, razlog?}`). Announcements do not touch attendance or grading.
- **Tests:** `TerminiTest`, `RasporedServiceDbTest` (also the overlap 400 and lost cancellations), `NajavaServiceDbTest` (older generation by
  activity/check-in, threshold, one notification for 8 parallel announcements, no reason in the teacher mail, the next-4 window),
  `TerminServiceDbTest` (mails via `LazniMejlServis`, `posaljiMejl=false`, one mail per address, dashboard suggestion),
  `MejlObavestavanjeStudenataTest` (dedupe, full queue -> `neposlato`, no SMTP), `CiscenjeNajavaDbTest`,
  `CasoviPublicRestIT` (whole chain, no counts or names in student JSON), `V18MigracijaDbTest`. Time: `service/raspored/RasporedSatConfig`
  (`@Primary` movable clock, dates in 2030 so they never meet other test data); fixture `RasporedPodaci` on top of `service/cas/CasPodaci`.

## Student account, phases 2 and 3 (subjects, history, practice, presentation review, grades)

Branch `feature/studentski-portal-2` (as of 2026-10-29 not on staging). Spec: deploy repo
`docs/superpowers/specs/2026-10-28-studentski-portal-design.md`, sections 5, 6, 7 and **12** (revision 2026-10-29, wins where it differs).
Package `portal` in `entity`, `repository`, `service`, `rest`, `dto`.
- **Who is the student:** only `StudentAutentikacija` (session). His groups only from `KontekstStudenta.Kontekst.grupe(predmetId)` (own group
  plus, **per subject**, the groups of that subject's lectures where he has an activity or a check-in: a repeater sees the younger generation
  only in the subject he attends with it; `GrupeStudenta.dodatne` is keyed by subject); predmeti = subjects with a lecture of the own group plus
  subjects with an extra group (`KontekstStudenta.predmeti`). Never read `student.grupa` in a student query and never merge the extra groups
  across subjects. Anything foreign or missing is the same **404 `Nije pronađeno.`** (`KontekstStudenta.nema()`), never 403.
- **Opened for practice (`otvorene_teme`, V20):** `TemeZaVezbanje.krajIzvodjenja` is called by `IzvodjenjeService.zavrsi` (ZAVRSI and the 12 h
  auto end) in the same transaction, **before** the "Ne čuvaj" deletion: the leaves of the variants actually drawn in the run's ZADATAK rounds
  (`ZadatakSnimak.varijante[].grupaId`) open for the run's group (`CAS`, insert "if missing" via `INSERT ... SELECT ... ON DUPLICATE KEY`, so a
  deleted leaf never fails the end). Never at round opening (a student would spin "next task" until his class variant). Manual
  (`RUCNO`): `PUT|DELETE /banka/grupe/{id}/otvoreno/{grupaStudenataId}`, `GET /banka/grupe/{id}/otvoreno` (panel per student group: OTVORENO,
  PREKO_TEME, DELIMICNO, ZATVORENO); closing deletes the records of the node **and its whole subtree**; an open ancestor keeps it open. Open
  leaves = for each record of the student's groups, `StabloPredavanja.opis(node).listovi()` (same exclusion rule as the class draw; the node
  itself is never skipped). Only leaves are practised.
- **Shown slides (`prikazani_slajdovi`, V20):** `IzvodjenjeService.idiNa` calls `TemeZaVezbanje.prikazan` for runs with a group, one row per
  (group, slide, run) (insert "if missing"). A slide is visible to the group when at least one of its runs is `ZAVRSENO`; the FK to the run is
  `ON DELETE CASCADE`, so deleting a run (e.g. a dry run) hides what only that run revealed. The V20 first fill is conservative (only slides with
  a round in the run and the slide the run stopped on with `prikaz = SLAJD`): under-revealing is fine, over-revealing never.
- **Practice (`VezbanjeStudenta`, table `vezbanja`):** `POST /public/nalog/vezbanje {tipId, nivo?, novi?, razlog?}` (`razlog`: "Podaci o
  učenju"). Without `novi=true` ("Novi
  zadatak") it returns the student's newest untouched attempt (no check, no solution) of that leaf (and level) younger than 10 min, so a reload
  inserts nothing. Otherwise it draws from `KandidatiZadatka.kandidati(stablo, ...)` (the tree built once per request; AKTIVNA with SVG,
  `Random` bean), avoiding the student's last 5 variants of that leaf when there is a choice (and the last one when possible), at most 60 new
  draws per student per hour (`pokusaji`, kind `VEZBANJE_IZVLACENJE`, 429 `Previše novih zadataka za sat vremena. ...`); returns SVG + schema
  **without** answers (`ZadatakVezbanja`). **A variant in a round snapshot of an `AKTIVNO` run (`PitanjeRundaRepository.naCasu`) is never
  drawn** (409 `Zadaci ovog tipa su upravo na času; pokušaj posle.` when that leaves nothing), and `provera`/`resenje` of an attempt with such a
  variant answer 409 `Ovaj zadatak je upravo na času; pokušaj posle.`: otherwise a student draws in a second tab until he gets the variant on the
  board and takes its solution. `provera` grades with `OcenaZadatka.oceni` over the **current** variant and schema (same 400 messages as in
  class) and returns only true/false per field; after "Prikaži rešenje" a check still answers but counts nothing (`brojProvera`,
  `prvaProveraTacno`, `tacno` unchanged). `resenje` returns `resenjeSvgId` and `tacneVrednosti`. Both go through `pokusajId` + the session
  student (`findForUpdate`), and re-check that the variant is still AKTIVNA and its leaf still open (else 404). 409 `Za ovaj nivo nema zadataka.`
  / `Ovaj tip trenutno nema zadataka.`. No points, no activities. The cleanup no longer deletes attempts, untouched ones included (they used to go
  after 30 days); an attempt goes only with its student or its variant (FK `ON DELETE CASCADE`, see "Podaci o učenju", which also has the V34
  timing columns).
- **History (`IstorijaStudenta`):** my tasks from class = `zadatak_dodele` of participants with `student_id` = me in `ZAVRSENO` runs, everything from
  the round snapshot (solution shown even if not released in class); review = current slide version, only visible slides, DTO `SlajdPregleda`
  without `beleske`/`serija`/`izvor` (PLATNO without strokes). **PITANJE comes from the round snapshot** of the newest round of that slide in an
  ended run with one of the student's groups (text, options, correct answer, `prihvatljiviOdgovori`; `tacanPoznat=true`), never from the
  current slide: an edit for another group must not leak the new answer to earlier groups. Without such a round: current question without any
  answer field (`tacanPoznat=false`). "Tvoj odgovor" from the student's own last answer.
- **Grades (`ObjavaOcenaServis`, tables `objave_ocena` + `objavljene_ocene`):** nothing about grades reaches a student until the teacher
  publishes for subject + group (`PUT /ocenjivanje/predmet/{p}/objava/{g}`; `GET ...?grupa=` state; `DELETE` withdraws). Publish = snapshot per
  student from `OcenjivanjeService.getRezultati` (`SnimakOcene` JSON: proposal, total, pre-exam, activity, homework, points per test type);
  re-publish replaces the group's snapshot. Publish first inserts the row "if missing" (`ObjavaOcenaRepository.obezbedi`, `INSERT ... ON
  DUPLICATE KEY`) and only then locks it: `findForUpdate` on a missing row takes only a gap lock, and a double click on the first publish
  deadlocked. A student sees only his own row of his **own** group's publication, and only a publication from the current school year (a
  repeater's old group does not show last year's proposal).
- **Statistics:** `GET /predmeti/{id}/vezbanje/statistika?grupa=&od=&do=` (`StatistikaVezbanja`), aggregate per leaf only. The attempt count is
  `COUNT(*)` of the draws, so since untouched attempts are kept ("Podaci o učenju") it includes them. Untouched attempts the old cleanup
  deleted before this release do not come back: counts for periods before about (release date − 30 days) hold only worked attempts and are not
  comparable with later ones.
- **Student paths** (all STUDENT in `PristupMatrica`, OSIV off under `/public/nalog/**`, DTOs built in the service transaction): `GET
  /public/nalog/predmeti`, `GET /public/nalog/predmeti/{id}/{prisustvo,vezbanje,moji-zadaci,prezentacije,ocena}`, `GET
  /public/nalog/prezentacije/{id}`, `POST /public/nalog/vezbanje`, `POST /public/nalog/vezbanje/{pokusajId}/{provera,resenje}`, `GET|PUT
  /public/nalog/podesavanja` (`{mejlOtkazanCas}`); `GET /public/nalog/ja` now also has `grupa` and `generacija`.
- **Settings (`podesavanja_studenta`, V20, `PodesavanjaStudentaServis`):** one row per student only after the first change (no row = defaults;
  upsert `INSERT ... AS novo ON DUPLICATE KEY UPDATE`). `mejlOtkazanCas` ("Javi mi mejlom kad je čas otkazan", default true) is read by
  `MejlObavestavanjeStudenata`, the only path that mails a student about a schedule change (cancelled and restored): students who switched it
  off are dropped before the address dedupe and the `mejlStudentimaIzvrsilac` queue, so they count in neither `obavesteno` nor `neposlato`
  (`MejlObavestavanjeStudenataTest`, `TerminServiceDbTest`). A later channel keeps filtering there.
- **Tests:** `PortalDbTest` (three students: two groups and a repeater; nothing open while the run lasts, only drawn leaves, Ne čuvaj, manual
  open/close, practice + IDOR, variant live in class (409, never drawn), reuse + 60/h, check after solution, extra group only for its
  subject, PITANJE review from the snapshot after an edit, deleted run hides its slides, concurrent first publish, last year's publication,
  settings, grades, the V20 first fill run twice, forbidden fields in every student JSON), `NalogPortalRestIT` (whole chain: 401, 404 text,
  origin check, teacher paths refuse a student session, settings GET/PUT), `TerminServiceDbTest` (a student who switched the mail off gets
  neither the cancel nor the restore mail).

## Aplikacija i obaveštenja (push, student bell, reminder; studentski deo faza 4)

Branch `feature/aplikacija-push` in all three repos. Spec: deploy repo `docs/superpowers/specs/2026-10-29-aplikacija-i-obavestenja-design.md`
(sections 5 and 6, 6.8 = the student bell), plan next to it. Migration **`V22__aplikacija_push.sql`** (additive: new tables `push_pretplate`,
`studentska_obavestenja`, `podesavanja_nastavnika_push`, `posle_casa_poslato`, push/bell columns on `podesavanja_studenta` with DDL defaults,
nullable `rasporedi.podsetnik_vreme` filled with 18:00 for existing periods). Package `push` in `entity`, `repository`, `service`, `rest`, `dto`.
- **Keys and crypto (JDK only, no library):** the VAPID pair lives in `kljucevi_aplikacije` (`PushKljucevi`, created once under the MySQL lock
  `gfs-vapid`, checked by a signature on load, never logged, **never rotated**: a new pair voids every subscription). `WebPushSifra` = RFC 8291
  `aes128gcm` (checked with the RFC vector), `Vapid` = RFC 8292 ES256 JWT (`aud` = endpoint origin, `exp` 12 h, `sub` = `mailto:` from
  `gfs.nastavnik.mejl` or the first `gfs.front.url`). No new env variable or secret.
- **Sending (`PushPosiljalac`):** endpoint host allow-list (`PushEndpoint`: `fcm.googleapis.com`, `*.push.apple.com`,
  `updates.push.services.mozilla.com`, `*.notify.windows.com`; https, default port, checked on subscribe **and** before every send: SSRF),
  `HttpPushTransport` without redirects, 10 s; own executor `pushIzvrsilac` (2 threads, queue 1000; a full queue drops the message, never
  blocks), so login codes on `mejlIzvrsilac` never wait. 2xx resets errors, 404/410 delete the subscription, 5 consecutive errors delete it.
  Logs carry only `PushEndpoint.trag` (host + 8 hex of the hash), never the endpoint, keys or content. **Push work triggered by a commit runs on
  the push thread** (`uPozadiniPosleCommita`, `uPozadini` from an `AFTER_COMMIT` listener): in `afterCommit` the request thread still holds its
  connection, and a `REQUIRES_NEW` read there would take a second one (a burst of public requests exhausted the pool of 10 in
  `ObavestenjeMejlIT`). Tests never reach a real push service: `gfs.push.http=false` in test resources, `LazniPushTransport`.
- **Subscriptions (`PushPretplate`):** owned by the device from the session (student `studentski_uredjaji` row or teacher `nastavnicke_sesije`
  row), never by an id from the request; one per device (a new one replaces it), the same endpoint moves to the new owner (shared phone). Limits
  per device in `pokusaji`: 20 subscribes/h (`PUSH_PRETPLATA`), 5 test pushes/h (`PUSH_PROBA`). Logout, logout everywhere and device revocation
  delete the device's subscriptions; the sender skips a subscription whose owner is no longer valid.
- **Student bell = the only source of student pushes (`StudentskaObavestenja`, table `studentska_obavestenja`):** every event writes one row per
  student in the event's transaction (content frozen, unique `(student_id, kljuc)`, so a repeated event writes and pushes nothing), regardless
  of switches; bell switches filter what the bell shows, push switches filter what is sent. Kinds: `PODSETNIK` (never shown in the bell),
  `OTKAZAN_CAS` and `ODRZAVA_SE` (always shown), `OCENE`, `POSLE_CASA` (switchable). `GET /public/nalog/obavestenja` = `{novo, stavke}` (the
  last 30 visible, newest first, `novo` = newer than `podesavanja_studenta.zvono_otvoreno`); `POST /public/nalog/obavestenja/otvoreno` sets
  it (per student, across devices). Mail stays only for the cancellation (`MejlIPushObavestavanje` composes mail + push behind
  `ObavestavanjeStudenata`; `posaljiMejl=false` sends neither; `PromenaTerminaOdgovor.pushPoslato` is the number of queued pushes).
- **Events:** reminder `PodsetnikPosao` (every 5 min, `gfs.push.podsetnik.cron`, `-` disables; one per student per day at the earliest reminder
  time of his periods, skips cancelled termini and termini he announced absence for, catches up at most 3 h and never after 22:00; the period's
  time is `rasporedi.podsetnik_vreme`, 06:00-21:30, `RasporedCmd.podsetnik`/`podsetnikVreme`, null = off); cancelled / restored termin
  (`TerminService`); grades published or re-published (`ObjavaOcenaServis`, never on withdrawal, text without numbers); "posle časa"
  (`PosleCasaPosao`, every 5 min, `gfs.push.posle-casa.cron`; scheduled in `posle_casa_poslato` 30 min after the group's last run ends, only
  when something became visible to the group for the first time, same day, 07:00-22:00). Teacher push (`PushNastavniku`): every new row in
  `obavestenja` goes to the teacher's subscriptions unless its kind is switched off in `podesavanja_nastavnika_push`. Texts (`PushTekstovi`) are
  built only from teacher-entered data and counts: **never a grade, another student's name, an absence reason or text typed by a student**
  (lock screen).
- **Paths:** STUDENT `GET|PUT|DELETE /public/nalog/push`, `POST /public/nalog/push/proba`, `GET /public/nalog/obavestenja`,
  `POST /public/nalog/obavestenja/otvoreno`; ADMIN `GET|PUT|DELETE /push`, `POST /push/proba`, `GET|PUT /push/podesavanja`. `GET .../push` =
  `{javniKljuc, pretplacen}`; `PUT` body `{endpoint, p256dh, auth}` (base64url, 65 and 16 bytes). `PUT` and `DELETE` take an optional
  `?sinhronizacija=1` that only labels the learning event ("Podaci o učenju"); bell pushes carry the bell kind as the last JSON field `vrsta`.
  `PodesavanjaNaloga` gained `pushPodsetnik`,
  `pushOtkazanCas`, `pushOcene`, `pushPosleCasa`, `zvonoOcene`, `zvonoPosleCasa` (a `PUT` without them keeps the stored values). Nothing new for
  nginx (`/api/public/nalog/...` is already public).
- **Cleanup (`CiscenjePrijave`):** subscriptions whose device or session expired or was revoked more than 30 days ago, bell rows older than 90
  days, `posle_casa_poslato` older than 60 days.
- **Tests:** `PushTekstoviTest`, `WebPushSifraTest` (RFC vector), `PushDbTest` (subscriptions, ownership, limits, bell), `PushPortalDbTest`
  (grades, after class), `PushRasporedDbTest` (reminder rules, cancellation, teacher push), `CiscenjePrijaveIT`, `PristupMatricaTest` snapshot.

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

## Brza anketa (quick class poll)

Branch `feature/brza-anketa` in all three repos. Spec: deploy repo `docs/superpowers/specs/2026-11-23-brza-anketa-design.md` (mockup next to it).
An organisational question to students during a lecture ("Pauza?", "Kolokvijum ovog ili onog datuma?"), **not** a slide: it never touches runs,
`StanjeService`, STOMP, rank or activities, and "Ne čuvaj" of a run does not delete it. Only choices (one or several of 2-10 answers), no free text,
no correct answer. Package `anketa` in `entity`, `repository`, `service`, `rest`, `dto`; Flyway **`V27__brza_anketa.sql`**.
- **Tables:** `ankete_folderi` (name, `rb`), `ankete_sabloni` (saved questions: answers as a JSON array via `StringListJsonConverter`, audience,
  `trajanje_sekunde` only for `NA_CASU`, `rok_sati` 1-336 only for `GRUPA`, shortcut look `precica`/`precica_rb`/`ikonica`/`boja`/`kratak_naziv`/
  `pokreni_odmah`, launch counter; `folder_id` `SET NULL`), `ankete` (a snapshot of question and answers at launch; `sablon_id` and `predavanje_id`
  `SET NULL`, `grupa_id` always set and `CASCADE`, `otvoreno`/`rok`/`zatvoreno`, `rezultat_prikazan`, `izvor` `NASTAVNIK|CLAUDE`), `ankete_glasovi`
  (`UNIQUE(anketa_id, student_id)`, `opcije` = ascending indexes `"0,2"`, both FKs `CASCADE`), and `podesavanja_studenta.push_ankete` (default 1).
- **State is computed, nothing is scheduled** (`AnketaPravila.stanje`): open while `zatvoreno IS NULL`, `rok` has not passed and, for `NA_CASU`, the
  lecture exists, is not finished and less than 5 h passed since launch (`NAJDUZE_NA_CASU`, so a forgotten "Završi predavanje" cannot leave it open
  forever; deviation from the spec, which has no 5 h cap). The effective close time is the earliest of `zatvoreno`, a passed `rok` and the 5 h cap.
  `PredavanjeService.zavrsiPredavanje` calls `AnketaService.zatvoriNaKrajuPredavanja` (`MANDATORY`, after the lecture row lock) so class polls get
  the real close time; group polls run until `rok`.
- **Who may vote** (`AnketaService.glasaj`, student id only from the session): `NA_CASU` = a `cekiranja` row for the poll's lecture; `GRUPA` =
  `studenti.grupa_id = ankete.grupa_id` **or** checked in on the poll's lecture (older students in class). Order of checks: 404 `Anketa nije
  pronađena.`, 403 `Ova anketa nije za tebe.`, 409 `Anketa je zatvorena.`, 400 (`Izaberi jedan odgovor.`, `Izaberi bar jedan odgovor.`, `Neispravan
  odgovor.`). A new vote replaces the old one with a native `INSERT ... AS novo ON DUPLICATE KEY UPDATE` (parallel double tap = one row); the vote
  takes `FOR SHARE` on the poll row, close/result/delete take `FOR UPDATE`. **Lock order: lecture row, then poll rows**; nothing locks a lecture
  after a poll.
- **Launch (`pokreni`)**: `NA_CASU` locks the lecture (`findByIdForUpdate`; must exist 404, not finished 409 `Predavanje nije u toku.`, have a group
  409 `Predavanje nema grupu.`), closes the open class poll of that lecture (at most one open per lecture), `rok = otvoreno + trajanjeSekunde`
  (10-1800, null = until closed). `GRUPA`: `grupaId` or the lecture's group (a different one is 400 `Grupa nije grupa predavanja.`), `rok` required,
  in the future, at most 14 days (400 `Rok mora biti u narednih 14 dana.`), at most 5 open per group (409). `sablonId` bumps the template's counter
  (404 when missing); the template itself is never changed by a launch. Limits: 200 templates, 30 folders (names unique case-insensitively, 409),
  12 shortcuts (409), counted without locks.
- **Numbers for the teacher:** `glasovi` per answer (sum per option for multi-answer), `brojGlasalo` = students who voted, `brojMogucih` = union of
  eligible students and voters (never below `brojGlasalo`). **Anonymity: no teacher or MCP response carries a student id, a name or an
  individual vote** (`AnketaDetails`, `AnketaInfo` have only sums; checked in `AnketaRestIT` and `AnketeAlatiDbTest`).
- **Student set** (`zaStudenta`, also in `CasStanje.ankete`): polls he may vote in that are open, or closed with a shown result (class poll: while
  the lecture runs and at most 2 h after closing; group poll: 24 h after closing), newest first, at most 5; `mojGlas`, and `rezultat` only when
  `rezultatPrikazan`. `CasStanje` gained the last field `ankete` (never null; old constructors kept, `saAnketama`); the REST layer
  (`CasPublicRest`) fills it in a separate short read after check-in, so `CekiranjeService` and its lecture lock are unchanged.
- **Paths (exact names in spec 5):** ADMIN `GET|POST /ankete/sabloni`, `PUT|DELETE /ankete/sabloni/{id}`, `PUT /ankete/precice`, `POST /ankete/folderi`,
  `PUT /ankete/folderi/redosled`, `PUT|DELETE /ankete/folderi/{id}`, `POST /ankete` (201), `GET /ankete/aktivne?predavanjeId&grupaId` (open +
  closed with a shown result in the last 30 min; at least one parameter, 400 otherwise), `GET /ankete` (paging, sort only `otvoreno`, default
  `otvoreno desc`), `GET|DELETE /ankete/{id}`, `POST /ankete/{id}/zatvori` (idempotent), `PUT /ankete/{id}/rezultat {prikazan}`; STUDENT
  `GET /public/nalog/ankete`, `POST /public/nalog/ankete/{id}/glas {opcije}`; `GET /public/nalog/cas` (and `skeniraj`/`potvrdi`) carry `ankete`.
  All in `PristupMatrica` and the snapshot `src/test/resources/pristup-matrica.txt`. Nothing new for nginx.
- **Push and bell** (only through `StudentskaObavestenja`, one row per recipient in the launch transaction, key `ANKETA:<id>`; push after commit on
  the push thread, only to `push_ankete = 1`, `Prekidac.PUSH_ANKETE`): `ANKETA_CAS` (class poll; never shown in the bell, like `PODSETNIK`;
  title `Anketa: <question cut to 60>`, text `Dodirni i glasaj.`, path `nalog/cas`, tag `anketa-cas`, TTL to `rok` or 15 min, urgency high;
  recipients = checked in) and `ANKETA` (group poll; always shown in the bell; text `Glasaj do <dan d.m.> u HH:mm.`, path `nalog/pocetna`, tag
  `anketa-<id>`, TTL to `rok` capped at 24 h, normal; recipients = the group plus checked in on the poll's lecture). Texts in `PushTekstovi`
  (teacher's question and the deadline only). `PodesavanjaNaloga` gained the 8th field `pushAnkete` (a `PUT` without it keeps the stored value).
- **MCP (level "slobodno", no card):** facade `mcp/servis/McpAnkete` (calls only `AnketaService`/`AnketaSablonService`, listed in
  `McpOpsegTest.DOZVOLJENE_METODE`; `glasaj`, `zaStudenta`, `obrisi` and `zatvoriNaKrajuPredavanja` are in `ZABRANJENE_METODE`), tools
  `mcp/alati/AnketeAlati`: `ankete_sabloni`, `sacuvaj_sablon_ankete` (whole replace by `id`; without `id` the template with the same question
  text, case-insensitive, is updated instead of duplicated; `folder` by name, created when missing), `obrisi_sablon_ankete`,
  `sacuvaj_folder_ankete` (without `id` get-or-create by name), `obrisi_folder_ankete`, `poredjaj_precice`, `ankete_istorija` (filters predmet via
  the poll's lecture, grupa, predavanje; at most 50), `pokreni_anketu` (`izvor = CLAUDE`; fields not sent come from `sablonId`; `NA_CASU` without
  `predavanjeId` goes to today's single unfinished lecture, none 409, several 400 with the list; `GRUPA` with `rok` as ISO local time or `rokSati`;
  not idempotent), `zatvori_anketu`, `prikazi_rezultat_ankete` (`prikazan` default true). Every write tool takes `serija` (repo convention, only
  checked, nothing is stored per series). `vodic` topic `ankete` (`mcp/vodic-ankete.md`).
- **Rollback across V27:** an older image maps none of the new tables or the column, but it cannot read a `studentska_obavestenja` row of kind
  `ANKETA` or `ANKETA_CAS` (unknown enum constant, like `MNOGO_NAJAVA` in V18): run
  `delete from studentska_obavestenja where vrsta in ('ANKETA', 'ANKETA_CAS');` first.
- **Tests:** `AnketaPravilaTest` (pure rules), `AnketaServiceDbTest` (eligibility, parallel double tap, vote change, closing, new class poll and
  lecture end, numbers, student windows, limits, templates, Claude launch, bell and push via `LazniPushTransport`, clock `RasporedSatConfig` in
  2033), `AnketaSablonServiceDbTest` (templates, folders, shortcuts, limits; wipes both global tables), `AnketaRestIT` (whole chain, anonymity,
  origin check, 401/403), `V27MigracijaDbTest`, `AnketeAlatiDbTest`, `PushTekstoviTest`, `PushDbTest` (`pushAnkete`).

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
    `REZULTAT_TESTA`, see "Podaci o učenju") is 404 until the primerak is PREDAT, confirmed and
    (`ODMAH` or published); before publish `privremeno`, `polozio` null, `cekaPregled` = max points of manual tasks without manual points; per-task points
    and fields only when `detaljiVidljivi` (published with `tacni`, or `prikazNetacnih` and (published or smena closed)); `tacno`/`resenjeSvgId` only with a
    publish with `tacni`. `PolaganjeStudenta` carries `potvrdaIdentiteta`, `identitetPotvrdjen`, `rezultatDostupan`, `sledeci`; the subject list adds an
    unpublished allowed result as `privremeno: true, racunaSe: false`.
  - **Two tests in a row (24.14):** `OnlineTestService.zavrsi` does not shorten the RACUNAR session of a student who still has a DODELJEN/U_TOKU primerak
    on another ONLINE test of the same day whose smena is not closed; `PolaganjeStudenta.sledeci` (PREDATO only) is such a test with
    `ulazOtvoren`: first one the student already entered (U_TOKU, also from another device), then one with an open ulaz, then the rest,
    smallest id among equals (9.12.2026: a never-opened test with a smaller id used to hide the open one behind „Sledi: … Sačekaj“).
    `stanje` of a U_TOKU primerak from another device stays 409 `Test je otvoren na drugom uređaju.`; every new computer login is a new
    device, so the front offers „Nastavi na ovom računaru“ (`ulaz` with `preuzmi`, event PREUZEO) even when the first read is that 409.
- **Tests:** `BodovanjeZadatkaTest`, `IzvlacenjeTestaTest` (pure), `OnlineTestDbTest` (flow to publish, JSON keys, two devices, expiry with
  tolerance, parallel double submit, key correction vs manual points, bank 409, computer login; dorada: samo računar, identity and result before
  publish with JSON keys, teacher computer login 404/409/success, two tests in a row and identity inheritance only on the same device and day; its
  `napravi()` uses the pre-dorada settings so older cases stay as they were), `PristupMatricaKlasaTest` and the snapshot.

## Podaci o učenju (beleženje za analizu nastave)

Branch `feature/podaci-o-ucenju` in all three repos (plan item `T23`). Spec: deploy repo `docs/superpowers/specs/2026-12-04-podaci-o-ucenju-design.md`
(revision 9.12.2026: every event with its exact time plus one summary per visit). Why: at the end of a semester and **year over year**, per student,
subject and generation, Novica wants to relate how students follow the course and work at home (account visits, presentations and exam preparations,
files, practice, app and push) to test results and grades, and to see how his materials grew. Novica's rule is "za sad samo prikupljaj": **this release
only writes**, there is no screen, report, teacher endpoint or MCP tool for this data. Package `ucenje` in `entity`, `repository`, `service`, `rest`,
`dto`, plus `config/UcenjeConfig`. Migration **`V34__podaci_o_ucenju.sql`** (the plan said V33, but `V33__otkucaj_smene` took it on staging; the number is
fixed at the merge, see "Database").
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
- **Visit summary `POST /public/nalog/poseta`** (`PosetaCmd`, `PoseteUcenja.primi`): the front measures (active second = visible tab and a sign of
  activity in the last 120 s; slide seen = at least 50 % of the slide or at least 50 % of the viewport height covered by it, for 2 s
  (front rule); a summary every 60 s while active time grows and on hide / `pagehide`; hidden > 30 min starts a new visit id) and sends **cumulative** numbers. The only error is the shape: 400 `Neispravan zahtev.` for bad JSON, an
  unknown enum value, a negative number, a list over 200 or with `null`, `poseta` not `[A-Za-z0-9_-]{8,40}` (the same message for all, only the
  exception class is logged). Everything else is **204**, checked and cut silently:
  - **Accepted only after an opening or within a chain** (`PoseteUcenja.otvaranje`), by the same student: either the opening is in the last 24 h
    (the newest event of the same kind and object for `PREZENTACIJA`, `HTML`, `REZULTAT_TESTA`; for `VEZBANJE` a `vezbanja` row of that leaf,
    `objekat_id` = leaf, drawn in the last 24 h), or (**chain rule**, for a page left open longer than a day) he already has a visit of the same kind and
    object whose `poslednji_signal` (last summary) is in the last 24 h (`PosetaUcenjaRepository.lanac`, a scalar query run only when no opening is
    found). Both bounds are inclusive. That keeps a merge into the open visit and a new visit id (after 30 min hidden) alive as long as summaries keep
    coming at least once a day; a chain broken for more than 24 h is dropped until the next opening, and another student's chain never helps. A
    chain starts only from an opening, so a forged summary for a foreign object still leaves no trace. `predmet_id` comes from the opening
    (`VEZBANJE`: the leaf's subject in the bank), otherwise from the newest visit of the chain; `uredjaj` from the request, `rezim` from the first summary
    that has one; the subject never comes from the client.
  - **Caps:** `ukupno_sekundi` <= 21 600 (6 h) and <= the real time since the row's `pocetak` (the first summary) + 90 s; `aktivno` <= `ukupno`; the lists
    keep only ids of slides of that presentation (one query, `SlajdRepository.idsPrezentacije`), at most 200; `slajdova_ukupno` and `najdalji_slajd` are cut
    to the real slide count, `najdalji` <= `slajdova_ukupno`; `HTML`, `VEZBANJE` and `REZULTAT_TESTA` keep only the times. At most **120 new visits per
    student per hour** (counted from the table; merging into an existing visit is never capped) and at most **60 front events per student per hour**
    (`POST dogadjaj`); over a cap the answer is still 204, without a write. Check and insert are not atomic (overshoot at most the requests in flight).
  - **Merge:** `GREATEST` per number and the union of the lists (stored ids first), in one short `READ COMMITTED` transaction (2 s): `INSERT ... ON
    DUPLICATE KEY UPDATE id = id` (`PosetaUcenjaRepository.obezbedi`) first ensures the row, then `findForUpdate` locks and merges, so two first summaries
    at once give one row without a deadlock or a duplicate key. A row of another kind or object under the same visit id is left alone. Never throws
    (WARN like the events).
- **Access:** `POST /public/nalog/dogadjaj` and `POST /public/nalog/poseta` are **STUDENT** in `PristupMatrica` (snapshot updated): no session 401, a teacher
  (also with a student cookie in the same browser) 403, a computer session 403 `Na računaru je dostupan samo test.` (they are not in
  `PristupMatrica.racunar()`). The front goes quiet on 401/403. **Nothing new for nginx** (`/api/public/nalog/` is already public, zone `gfs_public`).
- **Practice (`VezbanjeStudenta`, V34 columns):** `NoviZadatakCmd.razlog` (`RazlogIzvlacenja` `PRVI` = the page drew on opening, `NIVO` = the student
  changed the level, `NOVI` = "Novi zadatak"; without it `NOVI` when `novi=true`, else null for an old client; an unknown value is 400 `Neispravan format
  podataka.`) and the drawn variant's `nivo` are stored only on a **new** draw (a returned untouched attempt stays as it was). Only an untouched attempt
  followed by a `NOVI` draw is a skipped task. The first **counted** check (the one that raises `broj_provera`: not after the solution, not a refused
  400/404/409) writes `prva_provera` and `prvo_uneto`, every counted check `poslednja_provera`, the first "Prikaži rešenje" `resenje_vreme`; times
  through the `Clock`. `prvo_uneto` (`VezbanjeStudenta.prvoUneto`) = JSON `kljuc -> value` as graded (BROJ/TEKST trimmed strings, sorted option ids),
  at most 2 000 code points and **valid JSON for every input the API accepts**: when too long, the longest text values are shortened (binary
  search, never inside a surrogate pair, escapes counted). The last resort, when even keys and options with empty texts do not fit, cuts the whole
  text to 2 000 code points and **is then not valid JSON**; the API cannot reach it (at most 10 fields with keys of up to 10 chars and 6 options:
  under 1 500 chars). **Pre-V34 rows (`nivo IS NULL`; every new draw writes `nivo`)
  get none of the timings**, also when worked on after the release, so "solution before trying" stays exact; their old columns change as before.
  **The cleanup no longer deletes untouched attempts** (`CiscenjePrijave` lost that rule): a drawn but unworked task is data. As a result the
  teacher statistic's attempt count (`StatistikaVezbanja`, `COUNT(*)`) now includes untouched draws. Those deleted before this release (older than 30
  days at each hourly run) do not come back, so practice counts for periods before about (release date − 30 days) hold only worked attempts and are
  not comparable with later ones.
- **Weekly materials (`StanjeMaterijalaPosao`):** cron **`gfs.ucenje.stanje.cron`** (default `0 30 4 * * MON`, `-` disables it; the tests disable it and
  call `upisi(<Monday>)`, which rejects any other day). One row per subject and week (`nedelja` = Monday) for **every** subject (zeros too, so the
  history has no gaps): `prezentacija`, `slajdova`, `priprema` (presentations with `ispit`), `fajlova`, `aktivnih_varijanti` (AKTIVNA in the PREDAVANJE
  bank), `otvorenih_tipova` (distinct bank nodes in `otvorene_teme` for any group; an open inner node counts once), `izvodjenja` (runs started in that
  week's school year, any status), `predavanja` (lectures of that school year up to the week's Sunday). One aggregate read, then `INSERT ... ON
  DUPLICATE KEY UPDATE` per subject in one transaction, so a second pass in the same week updates the same row, `upisano` included (the pass time
  from the `Clock`, truncated to ms, the same for every subject of the pass). **Startup catch-up:** on
  `ApplicationReadyEvent`, when the cron is not `-` and the current week has no row yet, it writes this week (Spring does not replay a missed trigger,
  and the spot box may be off on Monday at 04:30); `upisano` then tells a catch-up row (e.g. Thursday) from the Monday 04:30 snapshot. Errors are only
  a WARN with the class; never students or personal data.
- **Rollback across V34:** additive, the old image starts and writes nothing new; but a practice task drawn by the new image and **checked under the
  old one** gets `broj_provera > 0` without `prva_provera` (the old image does not know the column). Analysis therefore treats `prva_provera IS NULL
  AND broj_provera > 0` on a row with `nivo` set as **unknown** (not "solution before trying"), just like pre-V34 rows (`nivo IS NULL`).
- **Not in this release:** retention and pseudonymisation (spec 4.6: data with the name until the end of the school year after the student's last
  active year, then one random replacement id per student in `dogadjaji_ucenja`, `posete_ucenja` and `vezbanja`, results copied to an archive under it;
  earliest expiry 30.9.2028), the export for analysis and the analysis itself. They are a later plan item, due before 30.9.2028. Until then
  `dogadjaji_ucenja` and `posete_ucenja` rows go only with their student, and `stanje_materijala` rows only with their subject (no FK on
  `predmet_id`/`objekat_id` of the first two, so they outlive the object). **`vezbanja` rows also go with their variant:** `fk_vezbanja_varijanta`
  (V20) is `ON DELETE CASCADE`, and deleting a variant or its bank group refuses only variants used in class or on a test (409 `Korišćeno na času;
  arhiviraj.` / `Korišćeno na testu; arhiviraj.`), so deleting a practised variant or group deletes its practice attempts, worked ones included.
  Spec 4.3 accepts this: variants opened for practice are archived, not deleted. The notice to students ("Šta GFS beleži", tab Ja) is front
  work of the same release.
- **Tests** (throwaway MySQL on 3307, own database: `SPRING_DATASOURCE_URL=jdbc:mysql://localhost:3307/gftest_ucenje ./mvnw -B package`, never `shared-mysql`):
  `V34MigracijaDbTest` (own database `<test db>_v34`, recreated per test: a filled DB stopped at V33 migrates, a second migrate is a no-op, V34 again
  without history passes, the unique visit holds, `upisano` gets the DB default and refuses null, an early `stanje_materijala` without `upisano` gets
  it; its `PRE_UCENJA` changes with the migration number), `UcenjeShemaDbTest` (columns, types, cascades, an old practice row),
  `DnevnikUcenjaDbTest` (subject per kind, no student, teacher, switch, failing write, SQLState, caller transaction and rollback, locked table, `detalj`),
  `NalogPresretacTest` (path bounds, per-device threshold, clock moved back, cleanup), `DogadjajiNalogaIT` (whole chain per event, 404 writes nothing,
  `?pregled`, `/f` only for a student, push re-sync label, `NALOG` once in 10 min, exclusions, `/casovi` not excluded, classroom, teacher, failing write
  keeps the answer), `NalogUcenjeRestIT` (only the three front kinds, `detalj`, 60/h, visit after opening, 120/h, 400, teacher 403, 401 and computer 403),
  `PoseteUcenjaDbTest` (merge, 24 h rule, chain rule: merge and new visit after 24 h, broken chain, another student's chain, practice chain, all
  caps, foreign slides, the race of two first summaries), `StanjeMaterijalaDbTest` (counts, school-year bounds, Monday only, schedule, catch-up,
  `upisano`), `UredjajIzZahtevaTest`, `PrvoUnetoTest`, the new practice cases in `PortalDbTest` (level and reason, first
  check once, solution time, solution before trying, pre-V34 row, untouched attempt still there after 31 days), `NalogPortalRestIT.razlogIzvlacenja`,
  `PushTekstoviTest.jsonNosiVrstuSamoKadJeIma` (student test push `PROBA`, teacher none), `PushDbTest.probaStizeSifrovanaSaVapidZaglavljem` and the
  `PristupMatricaTest` snapshot.

## Šifra predmeta i adrese `/student` (code of a subject)

Spec `docs/superpowers/specs/2026-12-07-sifra-predmeta-student-design.md` (deploy repo), plan next to it. The student account moved from
`/nalog` to `/student` on the front (`/student/<šifra>/ispiti` instead of `/nalog/predmet/1?deo=ispiti`); the backend API stays by id.
- **Code (`Predmet.sifra`, V35):** 2-6 characters `A-Z0-9` with at least one letter, stored upper case (`utility/SifraPredmeta.proveri`: strip,
  `toUpperCase(Locale.ROOT)`; 400 `Šifra je obavezna.` / `Šifra ima 2 do 6 znakova: slova A-Z i cifre, bar jedno slovo.`), never one of the reserved
  route words (`REZERVISANE`: CAS, JA, MOODLE, NALOG, UPIS, UZIVO, POMOC, ODJAVA, TEST; 400 `Šifra X je rezervisana.`; a new account route word
  must be added there and in the front list), unique (409 `Šifra X je zauzeta.`, also from the unique index in a race). Required on
  `POST /predmeti` (`CreatePredmetCmd.sifra`); set or changed by `PATCH /predmeti/{id}/sifra` (`SifraPredmetaCmd`, key required, unknown field 400;
  the same code is 200 without a change; a code is never removed). Old subjects have `null` until the teacher sets one.
- **Where it travels:** `PredmetInfo.sifra` (every teacher DTO that nests a subject), `PredmetStudenta.sifra` (`GET /public/nalog/predmeti`, the
  front resolves `/student/<šifra>` with it), `McpPredmetKontekst.sifra` (`kontekst`).
- **Server-sent links stay by id:** push and bell `putanja` (`PushTekstovi`) are `student`, `student/cas`, `student/predmet/<id>`, LTI redirects
  `/student`, `/student/moodle[?...]`, the login mail links `<front>/student`; never a code, so changing a code breaks no sent link. The front
  keeps `/nalog/**` as a permanent redirect (installed PWAs, old mails and pushes).
- Tests: `SifraPredmetaTest`, `PredmetSifraIT` (whole chain), the access snapshot (`PATCH /predmeti/{id}/sifra ADMIN`).

## Build & Run

```bash
# Build
./mvnw clean package

# Run
./mvnw spring-boot:run
```

### Docker

```bash
docker build -t gfs-backend .
```

Run the container with `SPRING_PROFILES_ACTIVE=server`. That profile expects the database at `shared-mysql:3306/gf` (user `gfs`) and takes the password only from the environment variable `SPRING_DATASOURCE_PASSWORD`. The container listens on 8080.

## Branching and CI

- Flow: `feature/* -> staging -> master`. PRs target `staging` by default; a release is a PR `staging -> master` (opened by
  Novica or on request). Never push directly to `master`; a direct push to `staging` is fine for quick experiments.
  `master` is protected: PR plus green check `build` required. This repo is public, so no secrets or real data in it.
- Staging: every push to `staging` is deployed automatically (about a minute) to `https://gfs.dev.trif.rs`
  (basic-auth, synthetic data only). The result shows up as commit status `staging-deploy`. Deploy details live in the
  wrapper repo `Novke/GFS-deploy` (`README.md`).
- CI: `.github/workflows/ci.yml`, job `build`, on PR and push to `staging`/`master`: temurin 21, service `mysql:8.0` (from `public.ecr.aws/docker/library/`, like the Dockerfile base images: anonymous Docker Hub pulls hit a per-IP rate limit on GitHub runners)
  (empty root password, DB `gftest`), `scripts/provera-migracija.sh` against the PR base (see "Database"), `./mvnw -B package` (all tests,
  including the `*IT` classes against real MySQL with the Flyway schema), then `docker build` and `bash latex-render/test/smoke.sh`.
- **Local tests on novica-dev** (3306 is `shared-mysql`, never use it for tests): a throwaway MySQL on 3307,
  `docker run -d --name gfs-redizajn-mysql -p 127.0.0.1:3307:3306 -e MYSQL_ALLOW_EMPTY_PASSWORD=yes -e MYSQL_DATABASE=gftest mysql:8.0`,
  then `SPRING_DATASOURCE_URL=jdbc:mysql://localhost:3307/gftest ./mvnw -B package` (runs every test, ITs included). If a
  migration changed (checksum mismatch), drop and recreate `gftest` first. The ITs are `@SpringBootTest @Transactional`
  and roll back, so they keep the DB clean; they only assert on rows they insert themselves.

## Database

MySQL database `gf` on localhost:3306. The schema is owned by **Flyway** (`src/main/resources/db/migration`), Hibernate only
checks it (`ddl-auto=validate`), so an entity change needs a new migration `V<n>__opis.sql`; never edit a migration that
is applied to a shared DB (prod `gf`, staging `gf_staging`).
- `V1` = schema of prod `gf` before onboarding (the baseline: an existing DB without `flyway_schema_history` gets a
  baseline at 1 via `baseline-on-migrate`, a fresh DB runs it). `V2` = onboarding, `V3` = search/sort indexes, `V4` = `beleske`
  (teacher notes). **V2-V4 and V6-V13 are idempotent** (`CREATE TABLE IF NOT EXISTS`; columns and indexes guarded by
  `information_schema` + `PREPARE`/`EXECUTE`, pattern in `V2__onboarding.sql`).
- **Rule: every new migration must be idempotent.** Staging `reset-db.sh` rebuilds `gf_staging` from the prod schema dump
  and a DB that already has the objects but no Flyway history must still migrate (no "Duplicate key name"/"already exists").
- **Versions:** `V5` is a deliberate permanent gap (never reuse it), `V6` = `prag_prolaza` (nullable `testovi.prag_prolaza`),
  `V7` = uživo (presentations, runs, participants, answers, media), idempotent. `V8` = platno (`slajdovi.platno` JSON, `prezentacije.tema`), idempotent. `V9` = `grupe.wa_link` (nullable), idempotent. `V10` = `prelaz_slajda` (nullable `slajdovi.prelaz_efekat`, `prelaz_smer`, `prelaz_ms`), idempotent. `V11` = `banka_zadataka` (tables `grupe_zadataka`, `varijante`, `varijanta_prilozi`, column `mediji.vrsta` `varchar(20) NOT NULL DEFAULT 'SLIKA'`, nullable `predmeti.latex_preambula`), idempotent. `V12` = `mcp_banka` (`izvor`/`serija` on groups, `ikad_odobrena`,
  `zamenjuje_id` and `serija` on variants, `serija` on presentations and slides, table `iskljucene_teme`; see "MCP za Claude-a"),
  idempotent. `V13` = slide Zadatak (`slajdovi` group/timer/count, `izvodjenja.boduje`/`resenje_prikazano`/`zadatak_broj_varijanti`,
  `ucesnici.student_id`, `odgovori.polja`/`varijanta_id`, table `zadatak_dodele`; see "Zadatak slide"), idempotent. `V14` = prijava
  (`V14__prijava.sql`). `V15` = nivo varijante (`V15__nivo_varijante.sql`: `varijante.nivo` `tinyint NOT NULL DEFAULT 2`, nullable
  `slajdovi.zadatak_nivo` and `izvodjenja.zadatak_nivo`; see "Variant level"), idempotent. `V16` = index, phone and code kind
  (`V16__indeks_telefon_kod.sql`, branch `feature/prijava-indeks-mejl`; re-check the number against `origin/staging` right before the merge):
  `kodovi_za_prijavu.nacin` (`NOT NULL DEFAULT 'MEJL'`); strips a `/YYYY` suffix from `studenti.indeks` when it equals `godina` and the short form
  collides with no other row of that year; phones of `studenti` and `prijave` to E.164 only for unambiguous forms (`+...` without separators, `00...`,
  `0` + 7-10 digits -> `+381`, `381` + 8-10 digits), the rest stays as typed; all idempotent and additive (an older image reads the text columns
  unchanged). `V17` = check-in (`V17__cekiranje.sql`, branch `feature/studentski-portal`; provisional, re-check against `origin/staging`
  before the merge): tables `cekiranja` (`UNIQUE(predavanje_id, student_id)`, index `(student_id, vreme)`, FKs `ON DELETE CASCADE`) and
  `cekiranja_na_cekanju` (PK `kljuc_hash`), nullable `predavanja.cekiranje_tajna` / `cekiranje_tajna_od`; idempotent and additive (an older image
  maps none of it, rollback needs no DB work). `V18` = timetable and absence announcements (`V18__raspored_najave.sql`, branch
  `feature/najava-odsustva`; re-check against `origin/staging` before the merge; portal phase 2, which had reserved "V18 (privremeno)", takes
  V20; V19 had been claimed by the presentation-order branch, which then took V21): tables `rasporedi`, `raspored_stavke`, `otkazani_termini`, `najave_odsustva` (FKs `ON DELETE CASCADE`), nullable
  `obavestenja.kljuc` with unique index `uk_obavestenja_kljuc`; idempotent and additive. An older image does not map the new tables, but it
  cannot read an `obavestenja` row of kind `MNOGO_NAJAVA` (unknown enum constant): before a rollback across V18 run
  `delete from obavestenja where vrsta = 'MNOGO_NAJAVA'`. `V19` = **permanently unused** (it was claimed by the presentation-order branch,
  but the portal merged first; never reuse the number).
  `V20` = student account phases 2 and 3 (`V20__studentski_portal.sql`, branch `feature/studentski-portal-2`): new tables `otvorene_teme`,
  `vezbanja`, `prikazani_slajdovi`, `objave_ocena`, `objavljene_ocene`, `podesavanja_studenta` only,
  plus a conservative one-time first fill in SQL (drawn leaves of finished runs; shown slides only where provable); additive.
  `V21` = vežba number of a presentation (`V21__vezba_prezentacije.sql`, branch `feature/redosled-prezentacija`): nullable `prezentacije.vezba`
  int, filled from names that start with `Vežbe N` / `Vezbe N`; idempotent and additive (an older image does not map it).
  `V22` = app and push (see "Aplikacija i obaveštenja"). `V23` = manual "older student" flag (`V23__stariji_student.sql`, branch `feature/stariji-student`):
  `studenti.stariji` tinyint(1) NOT NULL DEFAULT 0, idempotent and additive (the DDL default covers an older image's inserts, so a rollback needs no DB work).
  `V24` = MCP changes (`V24__mcp_izmene.sql`, see "MCP za Claude-a"). `V25` = Uživo moderation (`V25__moderacija_uzivo.sql`: nullable
  `ucesnici.utisan`, tables `oznake_ponasanja` and `zabrane_gostiju`; additive, see "Moderacija uživo"). `V26` = files for students
  (`V26__fajlovi_prezentacije.sql`, see "Fajlovi uz prezentaciju"). `V27` = quick class poll (`V27__brza_anketa.sql`, branch `feature/brza-anketa`,
  see "Brza anketa"): tables `ankete_folderi`, `ankete_sabloni`, `ankete`, `ankete_glasovi`, `podesavanja_studenta.push_ankete`;
  idempotent and additive (rollback: delete the `ANKETA`/`ANKETA_CAS` bell rows first, see that section). `V28` = drawing during a run
  (`V28__crtanje.sql`, branch `feature/crtanje-uzivo`: tables `crtezi_izvodjenja` and `table_predavanja`, nullable `izvodjenja.bela_slajd_id`;
  additive, see "Crtanje u izvođenju"). `V29` = round that does not count (`V29__runda_ne_racuna_se.sql`, branch `feat/runda-ne-racuna`:
  `pitanje_runde.ne_racuna_se bit(1) NOT NULL DEFAULT b'0'`; additive, an older image counts every round again; see "Rang tačnosti").
  `V30` = partial credit (`V30__delimicno_tacno.sql`, branch `feature/delimicno-tacno`, PR #55: nullable `odgovori.udeo` and
  `preocene_odgovora.staro_udeo`, both DOUBLE; backfill, see "Partial credit (udeo)"; additive, an older image ignores the columns).
  `V31` = exam preparation (`V31__ispit_prezentacije.sql`, branch `feature/materijali-ispiti`): nullable `prezentacije.ispit`
  varchar(80) and `prezentacije.ispit_datum` date; idempotent and additive (an older image ignores the columns, the unheld preparation's
  files then simply disappear from the account; rollback needs no DB work). See "Priprema za ispit".
  `V32` = online testovi (`V32__online_testovi.sql`, see "Online testovi (faze 1 i 2)"; claimed V31 on its branch, renumbered at the
  merge of `origin/staging`). `V33` = heartbeat of an online test shift (`V33__otkucaj_smene.sql`, same branch: nullable
  `test_smene.otkucaj` datetime(6); additive, an older image ignores it and simply has no outage compensation; see "Online testovi", "Nadoknada
  zastoja"). `V34` = podaci o učenju (`V34__podaci_o_ucenju.sql`, branch `feature/podaci-o-ucenju`; planned as V33, provisional until the merge
  into `staging`, and `V34MigracijaDbTest.PRE_UCENJA` moves with it): tables `dogadjaji_ucenja`, `posete_ucenja`, `stanje_materijala` (FKs `ON DELETE
  CASCADE`) and nullable `vezbanja.nivo`, `razlog`, `prva_provera`, `poslednja_provera`, `resenje_vreme`, `prvo_uneto`; idempotent and additive (an
  older image ignores the tables and columns and records nothing; rollback needs no DB work, but during a rollback window the pre-V34 image's hourly
  `CiscenjePrijave` again deletes untouched practice draws older than 30 days, so the skipped-task data this release keeps is lost for that
  period). See "Podaci o učenju". `V35` = šifra predmeta (`V35__sifra_predmeta.sql`, branch `feature/sifra-predmeta-student`: nullable
  `predmeti.sifra` varchar(6) with the unique index `uk_predmeti_sifra`; additive, an older image ignores it). See "Šifra predmeta".
  `V36` = invitations of the welcome mail (`V36__pozivi_studenata.sql`, branch `feature/mejl-dobrodoslice`): new table `pozivi_studenata`
  (FK `ON DELETE CASCADE`), additive, an older image ignores it and rollback needs no DB work. See "Mejl dobrodošlice".
  `V37` = vocative of a student's first name (`V37__vokativ_studenta.sql`, same branch): nullable `studenti.vokativ` varchar(40), idempotent
  column guard as in V2; additive, an older image greets by `ime` and rollback needs no DB work. See "Vokativ imena".
  **Next free version: `V38`** (`feature/ucionica-racunari`, `T20`, renumbers its migration to V38 or later at its merge).
- **The version number is decided at the merge into `staging`.** Parallel branches (MCP `feature/mcp-banka` = V12 if it merges
  first; slide "Zadatak" (project B) and the teacher login project ("prijava") take the next free number when they merge)
  cannot see each other, and git merges two files with the same version without a conflict. Before the merge, a branch whose
  number is already taken on `staging` renames its file to the next free version (allowed because a migration of an unmerged
  branch was never applied to a shared DB) and updates the comments that cite it; the PR description says the number is
  provisional.
  `scripts/provera-migracija.sh <ref>` (CI step "Verzije migracija su jedinstvene" against the PR base, `fetch-depth: 0`) fails on
  two migrations with one version, on a new version not above the highest in `<ref>` (Flyway would reject it on staging as
  "resolved locally but not applied") and on a file name that is not `V<n>__<opis>.sql`.
- `sql/views.sql` is historical, the view lives in `V1`.
- `scripts/flyway-provera.sh` checks the migrations against five scenarios: empty DB, `gf` and `gf_staging` schema dumps
  (`/data/tmp/redizajn-schema`), `vec_migrirana` (staging schema with the objects of every migration from V3 on already applied, no history)
  and `rollback` (the new jar migrates a `gf` schema, then the previous image `OLD_IMAGE`, default `gfs-backend:latest`, must start over it
  and pass one `PUT` of a slide; skipped with a message when the image is missing). Run `./mvnw -B -DskipTests package` first; it uses the
  test MySQL on 3307 and needs no preparation: it starts the container `gfs-redizajn-mysql` when stopped, creates it when missing
  (`mysql:8.0`, `--tmpfs /var/lib/mysql`, no volume) and stops it at the end, but only when it started it itself and no other run of the script
  is active (`flock`, so parallel runs share one container). A container that was already running (e.g. started by hand for `./mvnw` tests)
  is left running. Parallel worktrees pass their own `DB_PREFIX` and `APP_PORT` (e.g. `DB_PREFIX=fw_mcp_ APP_PORT=18092`): the
  script drops and recreates `${DB_PREFIX}*`.

## List and overview API conventions

New list endpoints follow one pattern (see `PredavanjeService.pretraga` as the reference):
- **Paging:** `Pageable` from Spring Data web, defaults/limits in `application.properties` (25 per page, max 100,
  `spring.data.web.pageable.serialization-mode=via-dto`, so a page is JSON `{content, page: {size, number, totalElements,
  totalPages}}` as `PagedModel`). Do **not** add `@EnableSpringDataWebSupport`: it switches off Boot's
  `DataWebAutoConfiguration` and with it these properties. The REST layer calls `PageableUtil.proveri(pageable, <SORT_POLJA>,
  <PODRAZUMEVANI_SORT>)` (whitelisted sort fields, `id desc` tiebreaker, 400 `Neispravan parametar: sort.`) before the service.
- **Filters:** one `*Filter` record per list (query params bound by Spring), turned into JPA `Specification`s in
  `repository/spec/*Specs` (`allOf` of small specs, each null-safe); text search and `LIKE` escaping via `SpecUtil.likeObrazac`.
  The school year filter `godina=Y` means 1 Oct Y - 30 Sep Y+1 (`SkolskaGodina`, also used with the `Clock` bean for "current").
- **Rows:** `*ListItem` DTOs (plain classes, mapped by hand because ModelMapper is STRICT), nested `*Ref` for small references
  (`PredmetInfo`, `GrupaInfo`, `DomaciPredavanjeRef`); overview/dashboard DTOs in `dto/pregled` are Java **records**.
- **Counters without N+1:** per-row counts (attendees, students in group, done homework) come from one aggregate query per
  page returning `[id, count...]` rows, turned into a map by `Brojaci.poId` / `Brojaci.mapa(redovi, kolona)`; an empty id set
  never hits the DB. Example: `AktivnostRepository.brojPrisutnihPoPredavanju` returns `brojPrisutnih` and
  `brojStarijihPrisutnih` (attendees outside the lecture's group, for "31/38 +3") in a single pass.

### Endpoints added by the UI redesign

- Lists: `GET /predavanja/pretraga`, `/domaci/pretraga`, `/test/pretraga`, `/studenti/pretraga` (filters, paging, sort as above).
- Dashboard and search: `GET /pregled/kontrolna-tabla` (next lecture, today's, "waiting for you" with lists capped at 10 plus
  totals `brojTestova`/`brojDomacih`/`brojPrijava`/`brojNezavrsenih`, this week's agenda), `GET /pretraga?q=` (global search, min 2 chars).
- Groups: `GET /grupe/{id}/pregled` (per-student stats for a subject), `GET /grupe/{id}/prisustvo` (attendance matrix).
- Students: `GET /studenti/{id}/predmeti` and `/studenti/{studentId}/predmet/{predmetId}` (per-subject student card);
  notes `GET|POST /studenti/{studentId}/beleske`, `PUT|DELETE /beleske/{id}` (Flyway `V4`).
- Homework: `POST /domaci/evidentiraj`, `POST /domaci/{id}/oslobodi`.
- Pass rate: optional per-test `pragProlaza` (points, `testovi.prag_prolaza`, validated 0..maxPoena): set on create (`POST /test`) and changed
  afterwards only by `PATCH /test/{id}/prag-prolaza` with `{"pragProlaza": n|null}` (null clears; works on finished tests too). The key is
  **required**: `{}`, a mistyped key, any extra field, a decimal (`20.5`, `20.0`) or a string is 400 `Neispravan format podataka.`
  (`PragProlazaCmd`: `@JsonCreator` with `required = true`, `@JsonAnySetter` that throws because the mapper skips unknown fields under
  `use-jackson2-defaults`, and `utility/CeoBrojDeserializer`, since the default `Integer` deserializer silently truncates decimals).
  `POST /test` takes `pragProlaza` through the same strict integer (`CreateTestCmd`, 20.5 is 400). `PUT /test/{id}` ignores it (it rejects finished tests and must not erase a threshold).
  No threshold = no pass concept (`procenatProlaznosti`, `brojPolozenih`, `brojPalih` are null). Rule in `utility/Prolaz` (poeni >= prag, not
  `prepisivao`; stored `polozio` is ignored); `PolaganjeRepository.statistikaPoTestu` mirrors it in JPQL, keep them in sync.
  The student overview (`StudentPregledTestInfo`, used by `GET /studenti/{id}`, `/studenti/{id}/predmet/{predmetId}`) carries `pragProlaza`
  (Integer, null = no threshold) and `polozeno` (Boolean from `Prolaz.polozenoIliNull`, null when the test has no threshold **or** `ostvareniPoeni` is null: an ungraded row is neither passed nor failed, same denominator as the test statistics); the stored
  `polozio` is no longer exposed by any DTO (`TestPolaganjeInfo` and `StudentPregledTestInfo` dropped it; the entity column stays).

## Frontend

Angular frontend expected at `http://localhost:4200` (CORS configured).

## Conventions

- DTOs use suffixes: `Info` (list view), `Details` (full view), `Cmd` (commands/inputs)
- Repositories extend Spring Data JPA interfaces
- Services contain business logic, REST controllers are thin
- Serbian language used in domain naming (Predmet, Grupa, Domaci, etc.)
