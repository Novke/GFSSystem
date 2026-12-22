# Baza, Flyway migracije, build i CI
Pročitaj kad: dodaješ ili proveravaš Flyway migraciju (V1–V39, sledeća V40), pokrećeš lokalni test MySQL/Docker ili proveravaš CI i `flyway-provera.sh`.

## Build & Run

```bash
# Build
./mvnw clean package

# Run
./mvnw spring-boot:run
```

### Docker

```bash
docker build -t gfs-backend .
```

Run the container with `SPRING_PROFILES_ACTIVE=server`. That profile expects the database at `shared-mysql:3306/gf` (user `gfs`) and takes the password only from the environment variable `SPRING_DATASOURCE_PASSWORD`. The container listens on 8080.

## Branching and CI

- Flow: `feature/* -> staging -> master`. PRs target `staging` by default; a release is a PR `staging -> master` (opened by
  Novica or on request). Never push directly to `master`; a direct push to `staging` is fine for quick experiments.
  `master` is protected: PR plus green check `build` required. This repo is public, so no secrets or real data in it.
- Staging: every push to `staging` is deployed automatically (about a minute) to `https://gfs.dev.trif.rs`
  (basic-auth, synthetic data only). The result shows up as commit status `staging-deploy`. Deploy details live in the
  wrapper repo `Novke/GFS-deploy` (`README.md`).
- CI: `.github/workflows/ci.yml`, job `build`, on PR and push to `staging`/`master`: temurin 21, service `mysql:8.0` (from `public.ecr.aws/docker/library/`, like the Dockerfile base images: anonymous Docker Hub pulls hit a per-IP rate limit on GitHub runners)
  (empty root password, DB `gftest`), `scripts/provera-migracija.sh` against the PR base (see "Database"), `./mvnw -B package` (all tests,
  including the `*IT` classes against real MySQL with the Flyway schema), then `docker build` and `bash latex-render/test/smoke.sh`.
- **Local tests on novica-dev** (3306 is `shared-mysql`, never use it for tests): a throwaway MySQL on 3307,
  `docker run -d --name gfs-redizajn-mysql -p 127.0.0.1:3307:3306 -e MYSQL_ALLOW_EMPTY_PASSWORD=yes -e MYSQL_DATABASE=gftest mysql:8.0`,
  then `SPRING_DATASOURCE_URL=jdbc:mysql://localhost:3307/gftest ./mvnw -B package` (runs every test, ITs included). If a
  migration changed (checksum mismatch), drop and recreate `gftest` first. The ITs are `@SpringBootTest @Transactional`
  and roll back, so they keep the DB clean; they only assert on rows they insert themselves.

## Database

MySQL database `gf` on localhost:3306. The schema is owned by **Flyway** (`src/main/resources/db/migration`), Hibernate only
checks it (`ddl-auto=validate`), so an entity change needs a new migration `V<n>__opis.sql`; never edit a migration that
is applied to a shared DB (prod `gf`, staging `gf_staging`).
- `V1` = schema of prod `gf` before onboarding (the baseline: an existing DB without `flyway_schema_history` gets a
  baseline at 1 via `baseline-on-migrate`, a fresh DB runs it). `V2` = onboarding, `V3` = search/sort indexes, `V4` = `beleske`
  (teacher notes). **V2-V4 and V6-V13 are idempotent** (`CREATE TABLE IF NOT EXISTS`; columns and indexes guarded by
  `information_schema` + `PREPARE`/`EXECUTE`, pattern in `V2__onboarding.sql`).
- **Rule: every new migration must be idempotent.** Staging `reset-db.sh` rebuilds `gf_staging` from the prod schema dump
  and a DB that already has the objects but no Flyway history must still migrate (no "Duplicate key name"/"already exists").
- **Versions:** `V5` is a deliberate permanent gap (never reuse it), `V6` = `prag_prolaza` (nullable `testovi.prag_prolaza`),
  `V7` = uživo (presentations, runs, participants, answers, media), idempotent. `V8` = platno (`slajdovi.platno` JSON, `prezentacije.tema`), idempotent. `V9` = `grupe.wa_link` (nullable), idempotent. `V10` = `prelaz_slajda` (nullable `slajdovi.prelaz_efekat`, `prelaz_smer`, `prelaz_ms`), idempotent. `V11` = `banka_zadataka` (tables `grupe_zadataka`, `varijante`, `varijanta_prilozi`, column `mediji.vrsta` `varchar(20) NOT NULL DEFAULT 'SLIKA'`, nullable `predmeti.latex_preambula`), idempotent. `V12` = `mcp_banka` (`izvor`/`serija` on groups, `ikad_odobrena`,
  `zamenjuje_id` and `serija` on variants, `serija` on presentations and slides, table `iskljucene_teme`; see `docs/agenti/mcp-alati-i-sadrzaj.md`),
  idempotent. `V13` = slide Zadatak (`slajdovi` group/timer/count, `izvodjenja.boduje`/`resenje_prikazano`/`zadatak_broj_varijanti`,
  `ucesnici.student_id`, `odgovori.polja`/`varijanta_id`, table `zadatak_dodele`; see `docs/agenti/uzivo-zadatak-i-bodovanje.md`), idempotent. `V14` = prijava
  (`V14__prijava.sql`). `V15` = nivo varijante (`V15__nivo_varijante.sql`: `varijante.nivo` `tinyint NOT NULL DEFAULT 2`, nullable
  `slajdovi.zadatak_nivo` and `izvodjenja.zadatak_nivo`; see Variant level in `docs/agenti/uzivo-zadatak-i-bodovanje.md`), idempotent. `V16` = index, phone and code kind
  (`V16__indeks_telefon_kod.sql`, branch `feature/prijava-indeks-mejl`; re-check the number against `origin/staging` right before the merge):
  `kodovi_za_prijavu.nacin` (`NOT NULL DEFAULT 'MEJL'`); strips a `/YYYY` suffix from `studenti.indeks` when it equals `godina` and the short form
  collides with no other row of that year; phones of `studenti` and `prijave` to E.164 only for unambiguous forms (`+...` without separators, `00...`,
  `0` + 7-10 digits -> `+381`, `381` + 8-10 digits), the rest stays as typed; all idempotent and additive (an older image reads the text columns
  unchanged). `V17` = check-in (`V17__cekiranje.sql`, branch `feature/studentski-portal`; provisional, re-check against `origin/staging`
  before the merge): tables `cekiranja` (`UNIQUE(predavanje_id, student_id)`, index `(student_id, vreme)`, FKs `ON DELETE CASCADE`) and
  `cekiranja_na_cekanju` (PK `kljuc_hash`), nullable `predavanja.cekiranje_tajna` / `cekiranje_tajna_od`; idempotent and additive (an older image
  maps none of it, rollback needs no DB work). `V18` = timetable and absence announcements (`V18__raspored_najave.sql`, branch
  `feature/najava-odsustva`; re-check against `origin/staging` before the merge; portal phase 2, which had reserved "V18 (privremeno)", takes
  V20; V19 had been claimed by the presentation-order branch, which then took V21): tables `rasporedi`, `raspored_stavke`, `otkazani_termini`, `najave_odsustva` (FKs `ON DELETE CASCADE`), nullable
  `obavestenja.kljuc` with unique index `uk_obavestenja_kljuc`; idempotent and additive. An older image does not map the new tables, but it
  cannot read an `obavestenja` row of kind `MNOGO_NAJAVA` (unknown enum constant): before a rollback across V18 run
  `delete from obavestenja where vrsta = 'MNOGO_NAJAVA'`. `V19` = **permanently unused** (it was claimed by the presentation-order branch,
  but the portal merged first; never reuse the number).
  `V20` = student account phases 2 and 3 (`V20__studentski_portal.sql`, branch `feature/studentski-portal-2`): new tables `otvorene_teme`,
  `vezbanja`, `prikazani_slajdovi`, `objave_ocena`, `objavljene_ocene`, `podesavanja_studenta` only,
  plus a conservative one-time first fill in SQL (drawn leaves of finished runs; shown slides only where provable); additive.
  `V21` = vežba number of a presentation (`V21__vezba_prezentacije.sql`, branch `feature/redosled-prezentacija`): nullable `prezentacije.vezba`
  int, filled from names that start with `Vežbe N` / `Vezbe N`; idempotent and additive (an older image does not map it).
  `V22` = app and push (see `docs/agenti/aplikacija-i-obavestenja.md`). `V23` = manual "older student" flag (`V23__stariji_student.sql`, branch `feature/stariji-student`):
  `studenti.stariji` tinyint(1) NOT NULL DEFAULT 0, idempotent and additive (the DDL default covers an older image's inserts, so a rollback needs no DB work).
  `V24` = MCP changes (`V24__mcp_izmene.sql`, see `docs/agenti/mcp-server-i-bezbednost.md`). `V25` = Uživo moderation (`V25__moderacija_uzivo.sql`: nullable
  `ucesnici.utisan`, tables `oznake_ponasanja` and `zabrane_gostiju`; additive, see `docs/agenti/uzivo-rang-moderacija-crtanje.md`). `V26` = files for students
  (`V26__fajlovi_prezentacije.sql`, see `docs/agenti/fajlovi-uz-prezentaciju.md`). `V27` = quick class poll (`V27__brza_anketa.sql`, branch `feature/brza-anketa`,
  see `docs/agenti/brza-anketa.md`): tables `ankete_folderi`, `ankete_sabloni`, `ankete`, `ankete_glasovi`, `podesavanja_studenta.push_ankete`;
  idempotent and additive (rollback: delete the `ANKETA`/`ANKETA_CAS` bell rows first, see `docs/agenti/brza-anketa.md`). `V28` = drawing during a run
  (`V28__crtanje.sql`, branch `feature/crtanje-uzivo`: tables `crtezi_izvodjenja` and `table_predavanja`, nullable `izvodjenja.bela_slajd_id`;
  additive, see `docs/agenti/uzivo-rang-moderacija-crtanje.md`). `V29` = round that does not count (`V29__runda_ne_racuna_se.sql`, branch `feat/runda-ne-racuna`:
  `pitanje_runde.ne_racuna_se bit(1) NOT NULL DEFAULT b'0'`; additive, an older image counts every round again; see `docs/agenti/uzivo-rang-moderacija-crtanje.md`).
  `V30` = partial credit (`V30__delimicno_tacno.sql`, branch `feature/delimicno-tacno`, PR #55: nullable `odgovori.udeo` and
  `preocene_odgovora.staro_udeo`, both DOUBLE; backfill, see `docs/agenti/uzivo-zadatak-i-bodovanje.md`; additive, an older image ignores the columns).
  `V31` = exam preparation (`V31__ispit_prezentacije.sql`, branch `feature/materijali-ispiti`): nullable `prezentacije.ispit`
  varchar(80) and `prezentacije.ispit_datum` date; idempotent and additive (an older image ignores the columns, the unheld preparation's
  files then simply disappear from the account; rollback needs no DB work). See Priprema za ispit in `docs/agenti/fajlovi-uz-prezentaciju.md`.
  `V32` = online testovi (`V32__online_testovi.sql`, see `docs/agenti/online-testovi.md`; claimed V31 on its branch, renumbered at the
  merge of `origin/staging`). `V33` = heartbeat of an online test shift (`V33__otkucaj_smene.sql`, same branch: nullable
  `test_smene.otkucaj` datetime(6); additive, an older image ignores it and simply has no outage compensation; see `docs/agenti/online-testovi.md`, "Nadoknada
  zastoja"). `V34` = podaci o učenju (`V34__podaci_o_ucenju.sql`, branch `feature/podaci-o-ucenju`; planned as V33, provisional until the merge
  into `staging`, and `V34MigracijaDbTest.PRE_UCENJA` moves with it): tables `dogadjaji_ucenja`, `posete_ucenja`, `stanje_materijala` (FKs `ON DELETE
  CASCADE`) and nullable `vezbanja.nivo`, `razlog`, `prva_provera`, `poslednja_provera`, `resenje_vreme`, `prvo_uneto`; idempotent and additive (an
  older image ignores the tables and columns and records nothing; rollback needs no DB work, but during a rollback window the pre-V34 image's hourly
  `CiscenjePrijave` again deletes untouched practice draws older than 30 days, so the skipped-task data this release keeps is lost for that
  period). See `docs/agenti/podaci-o-ucenju-dogadjaji.md` and `docs/agenti/podaci-o-ucenju-posete-i-vezbanje.md`. `V35` = šifra predmeta (`V35__sifra_predmeta.sql`, branch `feature/sifra-predmeta-student`: nullable
  `predmeti.sifra` varchar(6) with the unique index `uk_predmeti_sifra`; additive, an older image ignores it). See Šifra predmeta in `docs/agenti/domen-i-api.md`.
  `V36` = invitations of the welcome mail (`V36__pozivi_studenata.sql`, branch `feature/mejl-dobrodoslice`): new table `pozivi_studenata`
  (FK `ON DELETE CASCADE`), additive, an older image ignores it and rollback needs no DB work. See Mejl dobrodošlice in `docs/agenti/prijava-lti-i-mejlovi.md`.
  `V37` = vocative of a student's first name (`V37__vokativ_studenta.sql`, same branch): nullable `studenti.vokativ` varchar(40), idempotent
  column guard as in V2; additive, an older image greets by `ime` and rollback needs no DB work. See Vokativ imena in `docs/agenti/prijava-lti-i-mejlovi.md`.
  `V38` = scheduled exams (`V38__ispiti.sql`, branch `feature/zakazivanje-testova`): tables `ispiti`, `ispit_testovi`, `ispit_smene`,
  `ispit_studenti`, `ispit_student_testovi`, `ispit_zahtevi`; nullable `testovi.ispit_smena_id`/`ispit_test_id` and
  `prezentacije.ispit_tip_testa_id`; `podesavanja_studenta.push_ispiti` NOT NULL DEFAULT 1. Additive, but a rollback must delete the bell rows of
  the new kinds (`ULAZ_VAN_SMENE`, `ISPIT_*`), which an older image cannot read. See `docs/agenti/zakazivanje-ispita.md`.
  `V39` = test with a file (`V39__test_sa_fajlom.sql`, branch `feature/word-test`): tables `fajl_zadaci`, `test_fajl_definicije`, `test_predati_fajlovi`,
  `test_primerak_zahtevi`, `test_zalbe` and columns on `testovi` and `test_primerci`; additive, an older image starts but shows such a test as an online test
  without tasks. See `docs/agenti/test-sa-fajlom.md`.
  **Next free version: `V40`** (`feature/ucionica-racunari`, `T20`, renumbers its migration to V40 or later at its merge).
- **The version number is decided at the merge into `staging`.** Parallel branches (MCP `feature/mcp-banka` = V12 if it merges
  first; slide "Zadatak" (project B) and the teacher login project ("prijava") take the next free number when they merge)
  cannot see each other, and git merges two files with the same version without a conflict. Before the merge, a branch whose
  number is already taken on `staging` renames its file to the next free version (allowed because a migration of an unmerged
  branch was never applied to a shared DB) and updates the comments that cite it; the PR description says the number is
  provisional.
  `scripts/provera-migracija.sh <ref>` (CI step "Verzije migracija su jedinstvene" against the PR base, `fetch-depth: 0`) fails on
  two migrations with one version, on a new version not above the highest in `<ref>` (Flyway would reject it on staging as
  "resolved locally but not applied") and on a file name that is not `V<n>__<opis>.sql`.
- `sql/views.sql` is historical, the view lives in `V1`.
- `scripts/flyway-provera.sh` checks the migrations against five scenarios: empty DB, `gf` and `gf_staging` schema dumps
  (`/data/tmp/redizajn-schema`), `vec_migrirana` (staging schema with the objects of every migration from V3 on already applied, no history)
  and `rollback` (the new jar migrates a `gf` schema, then the previous image `OLD_IMAGE`, default `gfs-backend:latest`, must start over it
  and pass one `PUT` of a slide; skipped with a message when the image is missing). Run `./mvnw -B -DskipTests package` first; it uses the
  test MySQL on 3307 and needs no preparation: it starts the container `gfs-redizajn-mysql` when stopped, creates it when missing
  (`mysql:8.0`, `--tmpfs /var/lib/mysql`, no volume) and stops it at the end, but only when it started it itself and no other run of the script
  is active (`flock`, so parallel runs share one container). A container that was already running (e.g. started by hand for `./mvnw` tests)
  is left running. Parallel worktrees pass their own `DB_PREFIX` and `APP_PORT` (e.g. `DB_PREFIX=fw_mcp_ APP_PORT=18092`): the
  script drops and recreates `${DB_PREFIX}*`.
