# Uživo — prezentacije, izvođenja i WebSocket
Pročitaj kad: menjaš prezentacije, slajdove (INFO/PITANJE/PLATNO), prelaze, redosled vežbi, PPTX uvoz, medije, `/ws`/`/public/ws` STOMP, autorizaciju ili `StanjeService`.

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
  `RENDER_SVG` and answers 404 for anything else (see `docs/agenti/banka-zadataka-render-i-api.md`); slide and question images (`slikaId`) and PLATNO layers accept only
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
