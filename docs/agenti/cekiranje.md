# Čekiranje (QR prijava na čas)
Pročitaj kad: menjaš QR čekiranje (`/public/nalog/cas`, `/predavanja/{id}/cekiranje`, V17), `CekiranjeToken`, redosled brava na predavanju ili uslov čekiranja za ulazak u Uživo.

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
