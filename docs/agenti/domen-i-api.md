# Domen, struktura i opšti API
Pročitaj kad: menjaš domenske entitete, liste/pretrage/pregled, `Student.stariji`, `Predavanje.rb`, šifru predmeta (`Predmet.sifra`) ili prag prolaza testa.

Academic management system for Gradjevinski Fakultet Subotica (GFS).

## Tech Stack

- **Java 21** with **Spring Boot 4.1.1**
- **Jackson 3** (Boot 4 default) with `spring.jackson.use-jackson2-defaults=true`: keeps the Boot 3 / Jackson 2 JSON
  behavior the frontend and tests rely on (null into a primitive field gives 0, trailing text after the JSON is ignored,
  Jackson 2 property order). Without it a body like `{"x": null}` for an `int` would be a 400 instead of 0.
- **Spring Data JPA** with **MySQL** database, schema owned by **Flyway**
- **Lombok** for boilerplate reduction
- **MapStruct** and **ModelMapper** for DTO mapping
- **Spring Validation** for input validation
- **Spring AOP** for cross-cutting concerns
- **Spring AI 2.0.1** MCP server (`spring-ai-starter-mcp-server-webmvc`, MCP SDK 2.0.0, stateless) for Claude, see `docs/agenti/mcp-server-i-bezbednost.md`;
  **ArchUnit 1.5.1** (tests) guards its access boundary

## Project Structure

```
src/main/java/tri/novica/gfssystem/
├── advice/          # Exception handlers (ApiExceptionHandler)
├── config/          # Configuration (JacksonConfigs, uživo WebSocket/STOMP and scheduling)
├── dto/             # Data Transfer Objects
│   ├── aktivnost/   # Activity DTOs
│   ├── domaci/      # Homework DTOs
│   ├── grupa/       # Group DTOs
│   ├── ocenjivanje/ # Grading DTOs
│   ├── onboarding/  # Student onboarding DTOs (sessions, submissions, public form)
│   ├── predavanje/  # Lecture DTOs
│   ├── predmet/     # Subject DTOs
│   ├── student/     # Student DTOs (includes pregled/ subdirectory)
│   └── test/        # Test/Exam DTOs (includes tip/ subdirectory)
├── entity/          # JPA Entities
│   ├── converter/   # JPA converters
│   └── view/        # Database views
├── exceptions/      # Custom exceptions
├── mcp/             # MCP server for Claude: core (key filter, errors, patch, budget), alati/ (tools), servis/ (facades), rest/ (upload)
├── repository/      # Spring Data repositories
├── rest/            # REST controllers
├── security/        # Spring Security (SecurityConfig: MCP chain + main chain), PristupMatrica, sessions, CORS
├── service/         # Business logic services
├── utility/         # Utility classes (Mapper, Sorting)
└── validation/      # Custom validators
```

## Domain Entities

- **Predmet** - Subject/Course
- **Grupa** - Student group
- **Student** - Student
- **Predavanje** - Lecture
- **Aktivnost** - Student activity during lecture
- **Domaci** - Homework assignment
- **UradjenDomaci** - Completed homework
- **Test** - Exam/Test
- **TipTesta** - Test type
- **Polaganje** - Test attempt/result
- **TestGrupa** - Test group association
- **OnboardingSesija** - Onboarding session of a group (`onboarding_sesije`): public token, active flag, expiry, max submissions
- **Prijava** - A student's submission in a session (`prijave`), status `StatusPrijave` (`NA_CEKANJU`, `PRIHVACENA`, `ODBIJENA`)
- **Anketa**, **AnketaGlas**, **AnketaSablon**, **AnketaFolder** - Quick class poll, one vote per student, saved questions and their folders (see `docs/agenti/brza-anketa.md`)

## Manual "older student" flag (`Student.stariji`)

A teacher-only label for students who changed programme and count as part of a younger group (`V23`). It is set through `PUT /studenti/{id}`
(`UpdateStudentCmd.stariji`, `Boolean`: null leaves it as it is) and read by the teacher DTOs: `StudentInfo`, `StudentListItem`, `GrupaStudentInfo`,
`PredavanjeStudentInfo`, `DomaciStudentiInfo` (the homework view has no such column, so `DomaciService.getDomaci` fills it with one
`StudentRepository.stariji` query), `StudentPregledDetails`, and in Uživo `UcesnikStanje`, `UcesnikZadatka`, `RangTacnostiStavka` (one
`UcesnikRepository.findStariji` query per snapshot; typed-name guests have no student, so no flag).
- **It changes nothing else:** group, points, grade proposals, access, and the older counters `brojStarijihPrisutnih`, `brojStarijih`, `starijiOdGrupe`,
  which still mean "outside the group, from an older generation".
- **Students never see it:** `JavnaRangTacnostiStavka` has no such field, `RangTacnostiService.zaProjektor` passes `false`, and no phone, account or `/public/**` DTO
  carries it. Any new DTO under `/public/**` must keep it out.

## Lecture number (`Predavanje.rb`)

The number is per **group** (all subjects), because the unique key is `(rb, grupa_id)` (V1 `uk_predavanje_rb_grupa`).
- `POST /predavanja/start` gives `max(rb)` of the group + 1 (`PredavanjeService.sledeciRb`, `PredavanjeRepository.poslednjiRbGrupe`;
  1 for a group without lectures). The group row is locked first (`GrupaRepository.findByIdForUpdate`) and the method runs in
  READ COMMITTED, so two starts at once get N+1 and N+2 (in REPEATABLE READ the max would come from the snapshot before the lock).
  The dashboard suggestion (`PregledService`) uses the same rule.
- `PUT /predavanja/{id}` with a changed `rb`: 1-999 (`PredavanjeService.MAX_RB`, same as the front form), and a number another lecture of
  the same group already has is 400 `Grupa <naziv> već ima predavanje broj N. Izaberi drugi broj.` (a lecture without a group is not checked).
- Both save with `saveAndFlush`: a UNIQUE violation that slips past the check (a race) becomes the same 400, never a 500.
- Tests: `PredavanjeRedniBrojDbTest` (real MySQL: per-group numbering, duplicate 400, 4 parallel starts).

## Šifra predmeta i adrese `/student` (code of a subject)

Spec `docs/superpowers/specs/2026-12-07-sifra-predmeta-student-design.md` (deploy repo), plan next to it. The student account moved from
`/nalog` to `/student` on the front (`/student/<šifra>/ispiti` instead of `/nalog/predmet/1?deo=ispiti`); the backend API stays by id.
- **Code (`Predmet.sifra`, V35):** 2-6 characters `A-Z0-9` with at least one letter, stored upper case (`utility/SifraPredmeta.proveri`: strip,
  `toUpperCase(Locale.ROOT)`; 400 `Šifra je obavezna.` / `Šifra ima 2 do 6 znakova: slova A-Z i cifre, bar jedno slovo.`), never one of the reserved
  route words (`REZERVISANE`: CAS, JA, MOODLE, NALOG, UPIS, UZIVO, POMOC, ODJAVA, TEST; 400 `Šifra X je rezervisana.`; a new account route word
  must be added there and in the front list), unique (409 `Šifra X je zauzeta.`, also from the unique index in a race). Required on
  `POST /predmeti` (`CreatePredmetCmd.sifra`); set or changed by `PATCH /predmeti/{id}/sifra` (`SifraPredmetaCmd`, key required, unknown field 400;
  the same code is 200 without a change; a code is never removed). Old subjects have `null` until the teacher sets one.
- **Where it travels:** `PredmetInfo.sifra` (every teacher DTO that nests a subject), `PredmetStudenta.sifra` (`GET /public/nalog/predmeti`, the
  front resolves `/student/<šifra>` with it), `McpPredmetKontekst.sifra` (`kontekst`).
- **Server-sent links stay by id:** push and bell `putanja` (`PushTekstovi`) are `student`, `student/cas`, `student/predmet/<id>`, LTI redirects
  `/student`, `/student/moodle[?...]`, the login mail links `<front>/student`; never a code, so changing a code breaks no sent link. The front
  keeps `/nalog/**` as a permanent redirect (installed PWAs, old mails and pushes).
- Tests: `SifraPredmetaTest`, `PredmetSifraIT` (whole chain), the access snapshot (`PATCH /predmeti/{id}/sifra ADMIN`).

## List and overview API conventions

New list endpoints follow one pattern (see `PredavanjeService.pretraga` as the reference):
- **Paging:** `Pageable` from Spring Data web, defaults/limits in `application.properties` (25 per page, max 100,
  `spring.data.web.pageable.serialization-mode=via-dto`, so a page is JSON `{content, page: {size, number, totalElements,
  totalPages}}` as `PagedModel`). Do **not** add `@EnableSpringDataWebSupport`: it switches off Boot's
  `DataWebAutoConfiguration` and with it these properties. The REST layer calls `PageableUtil.proveri(pageable, <SORT_POLJA>,
  <PODRAZUMEVANI_SORT>)` (whitelisted sort fields, `id desc` tiebreaker, 400 `Neispravan parametar: sort.`) before the service.
- **Filters:** one `*Filter` record per list (query params bound by Spring), turned into JPA `Specification`s in
  `repository/spec/*Specs` (`allOf` of small specs, each null-safe); text search and `LIKE` escaping via `SpecUtil.likeObrazac`.
  The school year filter `godina=Y` means 1 Oct Y - 30 Sep Y+1 (`SkolskaGodina`, also used with the `Clock` bean for "current").
- **Rows:** `*ListItem` DTOs (plain classes, mapped by hand because ModelMapper is STRICT), nested `*Ref` for small references
  (`PredmetInfo`, `GrupaInfo`, `DomaciPredavanjeRef`); overview/dashboard DTOs in `dto/pregled` are Java **records**.
- **Counters without N+1:** per-row counts (attendees, students in group, done homework) come from one aggregate query per
  page returning `[id, count...]` rows, turned into a map by `Brojaci.poId` / `Brojaci.mapa(redovi, kolona)`; an empty id set
  never hits the DB. Example: `AktivnostRepository.brojPrisutnihPoPredavanju` returns `brojPrisutnih` and
  `brojStarijihPrisutnih` (attendees outside the lecture's group, for "31/38 +3") in a single pass.

### Endpoints added by the UI redesign

- Lists: `GET /predavanja/pretraga`, `/domaci/pretraga`, `/test/pretraga`, `/studenti/pretraga` (filters, paging, sort as above).
- Dashboard and search: `GET /pregled/kontrolna-tabla` (next lecture, today's, "waiting for you" with lists capped at 10 plus
  totals `brojTestova`/`brojDomacih`/`brojPrijava`/`brojNezavrsenih`, this week's agenda), `GET /pretraga?q=` (global search, min 2 chars).
- Groups: `GET /grupe/{id}/pregled` (per-student stats for a subject), `GET /grupe/{id}/prisustvo` (attendance matrix).
- Students: `GET /studenti/{id}/predmeti` and `/studenti/{studentId}/predmet/{predmetId}` (per-subject student card);
  notes `GET|POST /studenti/{studentId}/beleske`, `PUT|DELETE /beleske/{id}` (Flyway `V4`).
- Homework: `POST /domaci/evidentiraj`, `POST /domaci/{id}/oslobodi`.
- Pass rate: optional per-test `pragProlaza` (points, `testovi.prag_prolaza`, validated 0..maxPoena): set on create (`POST /test`) and changed
  afterwards only by `PATCH /test/{id}/prag-prolaza` with `{"pragProlaza": n|null}` (null clears; works on finished tests too). The key is
  **required**: `{}`, a mistyped key, any extra field, a decimal (`20.5`, `20.0`) or a string is 400 `Neispravan format podataka.`
  (`PragProlazaCmd`: `@JsonCreator` with `required = true`, `@JsonAnySetter` that throws because the mapper skips unknown fields under
  `use-jackson2-defaults`, and `utility/CeoBrojDeserializer`, since the default `Integer` deserializer silently truncates decimals).
  `POST /test` takes `pragProlaza` through the same strict integer (`CreateTestCmd`, 20.5 is 400). `PUT /test/{id}` ignores it (it rejects finished tests and must not erase a threshold).
  No threshold = no pass concept (`procenatProlaznosti`, `brojPolozenih`, `brojPalih` are null). Rule in `utility/Prolaz` (poeni >= prag, not
  `prepisivao`; stored `polozio` is ignored); `PolaganjeRepository.statistikaPoTestu` mirrors it in JPQL, keep them in sync.
  The student overview (`StudentPregledTestInfo`, used by `GET /studenti/{id}`, `/studenti/{id}/predmet/{predmetId}`) carries `pragProlaza`
  (Integer, null = no threshold) and `polozeno` (Boolean from `Prolaz.polozenoIliNull`, null when the test has no threshold **or** `ostvareniPoeni` is null: an ungraded row is neither passed nor failed, same denominator as the test statistics); the stored
  `polozio` is no longer exposed by any DTO (`TestPolaganjeInfo` and `StudentPregledTestInfo` dropped it; the entity column stays).

## Frontend

Angular frontend expected at `http://localhost:4200` (CORS configured).

## Conventions

- DTOs use suffixes: `Info` (list view), `Details` (full view), `Cmd` (commands/inputs)
- Repositories extend Spring Data JPA interfaces
- Services contain business logic, REST controllers are thin
- Serbian language used in domain naming (Predmet, Grupa, Domaci, etc.)
