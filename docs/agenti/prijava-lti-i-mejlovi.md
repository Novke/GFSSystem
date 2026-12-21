# Prijava — Moodle LTI 1.3, kod za diktiranje, mejl dobrodošlice i vokativ
Pročitaj kad: radiš na Moodle LTI 1.3 (`/public/lti/*`, JWKS, CORS), trodelnom indeksu (V16), kodu za diktiranje, izgledu mejlova, mejlu dobrodošlice (V36) ili vokativu imena (V37).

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
