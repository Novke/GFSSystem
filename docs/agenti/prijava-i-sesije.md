# Prijava — autorizacija, sesije, studentski nalog i obaveštenja
Pročitaj kad: menjaš `PristupMatrica`, kolačiće, nastavničku prijavu (`/auth/*`), studentsku prijavu kodom (`/public/nalog/*`), `IdentitetStudenta`, zaključavanje po indeksu, mejl servis ili čišćenje sesija.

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
  see `docs/agenti/uzivo-zadatak-i-bodovanje.md`): `NalogIdentitet` (`@Component`, `@Primary`) replaces `NemaIdentiteta`, which the auto-configuration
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
  The cleanup no longer deletes practice attempts (`vezbanja`), untouched ones included (`docs/agenti/podaci-o-ucenju-posete-i-vezbanje.md`). The 1/h
  teacher-mail rule reads `MEJL_NASTAVNIKU*` rows and the 1/24 h `PREVISE_KODOVA` rule reads resolved notifications, both survive far longer than their windows.
