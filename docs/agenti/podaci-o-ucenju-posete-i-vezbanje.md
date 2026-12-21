# Podaci o učenju — posete, vežbanje i nedeljni snimak materijala
Pročitaj kad: radiš na `/public/nalog/poseta` (`PoseteUcenja`, pravilo lanca, ograničenja, spajanje), V34 kolonama u `vezbanja`, `StanjeMaterijalaPosao` ili testovima učenja.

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
