# MCP za Claude-a — alati, slike, serije i upload
Pročitaj kad: radiš na MCP alatima za varijante, grupe, prezentacije, PNG/SVG renderu za Claude-a, `serija` oznaci, isključenim temama, `McpUploadRest` ili `McpTestKlijent`.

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
  `namena=fajl` is a file for students next to a presentation, `namena=zadatak` a secret file of a file test (never a `mediji` row,
  see `docs/agenti/test-sa-fajlom.md`, "Preko MCP-a").
- **Schema (`V12__mcp_banka.sql`; the number is provisional, see `docs/agenti/baza-i-migracije.md`):** `grupe_zadataka.izvor` (`varchar(20) NOT NULL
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
