# MCP za Claude-a — server, bezbednost i granice pristupa
Pročitaj kad: menjaš MCP server (Spring AI stateless), autentikaciju ključem, `SecurityConfig`/`PristupMatrica` za MCP, ArchUnit testove (`McpOpsegTest`), `McpOmotac`, greške ili budžet.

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
  `StudentiAlati`, `NastavaAlati`, `OceneAlati`, `FajlTestAlati`, `IspitiAlati`; 114 `@McpTool` methods, Serbian snake_case ASCII names, object parameter types (`Long`, `Boolean`), never primitives, every write tool takes a
  required `serija`), `servis/` (facades `McpKontekst`, `McpBanka`, `McpPrezentacije`, `McpFajlovi`, `McpIzvodjenja`, `McpAnkete`, `McpStudenti`, `McpNastava`, `McpOcene`, `McpFajlTest`, `McpIspiti`, the MCP DTO records `Mcp*` and the helpers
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
