# Uživo — rang tačnosti, moderacija i crtanje
Pročitaj kad: menjaš rang tačnosti (leaderboard), rundu koja se ne računa (V29), moderaciju uživo (sakrij/utišaj/izbaci/oznake, V25) ili crtanje u izvođenju (V28).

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
