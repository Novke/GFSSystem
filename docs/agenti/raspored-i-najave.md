# Raspored i najava odsustva
Pročitaj kad: radiš na rasporedu časova, otkazivanju/vraćanju termina, najavama odsustva studenata (`V18`), pragu najava (`MNOGO_NAJAVA`) ili predlogu sledećeg predavanja na kontrolnoj tabli.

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
  else the old heuristic; `rb` is the largest `rb` of that group + 1 (as `POST /predavanja/start`, see Lecture number in `docs/agenti/domen-i-api.md`). **Known limitation:** `Predavanje` has only a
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
