# Uživo — Zadatak slajd i delimični bodovi (udeo)
Pročitaj kad: radiš na `ZADATAK` slajdu, dodeli varijanti, nivou varijante (`nivo`, V15), `ZadatakRezultatBuilder`, delimičnom bodovanju (`udeo`, V30) ili preoceni odgovora.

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
  `Prijava studenata još nije dostupna.`; on branch `feature/prijava` the seam is live: `NalogIdentitet` (see `docs/agenti/prijava-i-sesije.md`) replaces
  `NemaIdentiteta`, so a scored run starts and its join takes the student from `gfs_student` (403 `Potrebna je prijava studenta.`
  without one).
- **Not done yet (BE-8):** activities in a scored run (attendance and solved tasks written to the lecture) are not implemented, also
  not with the login: a scored run takes the student but records nothing on the lecture yet. When it is added, manual activity
  edits in `PredavanjeService` must lock the lecture row first (plan task BE-8). **That locking is already in place** since the
  check-in work (see `docs/agenti/cekiranje.md`): every manual activity change locks the lecture row (`PredavanjeRepository.findByIdForUpdate`).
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
