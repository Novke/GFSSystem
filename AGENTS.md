# GFSSystem

Backend za akademski sistem Građevinskog fakulteta Subotica (GFS), pisan u Java 21 / Spring Boot 4.1.1 sa MySQL bazom i Flyway migracijama.
Repozitorijum je **javan**: u njemu nikada ne smeju biti tajne, lozinke, tokeni ni stvarni podaci studenata ili nastavnika.
Povezan je sa Angular frontendom `GFS-Front` (lokalno `http://localhost:4200`, CORS podešen) i wrapper repozitorijumom `Novke/GFS-deploy` (gde žive specifikacije, deploy skripte i staging/prod konfiguracija).
Za detalje pojedinih oblasti otvori odgovarajuću temu iz sekcije `Mapa tema` na dnu ovog fajla — nemoj pogađati domenska pravila bez čitanja teme.

## Commands

### Build i lokalno pokretanje

```bash
# Build i svi testovi (uključujući *IT protiv MySQL-a)
./mvnw clean package

# Lokalno pokretanje aplikacije
./mvnw spring-boot:run
```

### Lokalni testovi na `novica-dev` (MySQL na portu 3307)

Port `3306` je `shared-mysql` — **nikada ga ne koristi za testove**. Koristi jednokratni test MySQL na `127.0.0.1:3307`:

```bash
# Pokretanje test MySQL kontejnera (samo na 127.0.0.1!)
docker run -d --name gfs-redizajn-mysql -p 127.0.0.1:3307:3306 \
  -e MYSQL_ALLOW_EMPTY_PASSWORD=yes -e MYSQL_DATABASE=gftest mysql:8.0

# Svi testovi (uključujući *IT protiv pravog MySQL-a sa Flyway šemom)
SPRING_DATASOURCE_URL=jdbc:mysql://localhost:3307/gftest ./mvnw -B package

# Samo ciljani test (preporučeno na mašini sa malo RAM-a)
SPRING_DATASOURCE_URL=jdbc:mysql://localhost:3307/gftest ./mvnw -B test -Dtest=ImeTesta
```

- Ako je promenjena migracija (checksum mismatch), prvo obriši i ponovo napravi bazu `gftest`.
- `*IT` testovi su `@SpringBootTest @Transactional` i rade rollback (asertuju samo nad redovima koje sami ubace).
- Pojedini unit testovi (npr. `OnboardingServiceTest`, `PublicUpisRestTest`, `LatexDokumentTest`, `TerminiTest`) rade bez baze.
- Provera Flyway migracija (5 scenarija: prazna baza, `gf`, `gf_staging`, `vec_migrirana`, `rollback`): prvo `./mvnw -B -DskipTests package`, pa `scripts/flyway-provera.sh` (u paralelnim worktree-jevima prosledi sopstveni `DB_PREFIX` i `APP_PORT`).

### Docker i LaTeX render

```bash
# Backend Docker slika
docker build -t gfs-backend .

# Smoke test za latex-render kontejner
bash latex-render/test/smoke.sh
```

Kontejner se pokreće sa `SPRING_PROFILES_ACTIVE=server`, očekuje bazu na `shared-mysql:3306/gf` (korisnik `gfs`), lozinku čita isključivo iz `SPRING_DATASOURCE_PASSWORD` i sluša na portu `8080`.

## Branching & CI

- **Tok grana:** `feature/* -> staging -> master`.
- **PR-ovi podrazumevano ciljaju `staging`** (ne `master`). Izdanje je PR `staging -> master` (otvara Novica ili na njegov zahtev).
- Svaki push na `staging` se automatski deploy-uje na `https://gfs.dev.trif.rs` (~1 min, basic-auth, samo sintetički podaci, commit status `staging-deploy`).
- **CI (`.github/workflows/ci.yml`, job `build`):** pokreće se na PR i push na `staging`/`master` — Temurin 21, servis `mysql:8.0` (sa `public.ecr.aws/docker/library/` zbog Docker Hub rate limita), baza `gftest` bez root lozinke, koraci:
  1. `scripts/provera-migracija.sh <base-ref>` (provera jedinstvenosti i redosleda Flyway verzija protiv baze PR-a, `fetch-depth: 0`),
  2. `./mvnw -B package` (svi unit i `*IT` testovi),
  3. `docker build` i `bash latex-render/test/smoke.sh`.
- **Migracije i verzije:** broj verzije se konačno utvrđuje pri spajanju u `staging` (sledeća slobodna verzija: `V40`; vidi `docs/agenti/baza-i-migracije.md`). U PR opisu naglasi ako je broj privremen; pre spajanja preimenuj ako je broj u međuvremenu zauzet na `staging`.

### Never (tvrda pravila)

- **Nikada** ne guraj direktno na `master` (`master` je zaštićen: obavezan PR + zelen `build`).
- **Nikada** ne stavljaj tajne, lozinke, ključeve ni prave podatke studenata/nastavnika u ovaj javni repo (ni u testove ni u logove).
- **Nikada** ne pokreći testove protiv `shared-mysql` na portu `3306`.
- **Nikada** ne menjaj Flyway migraciju koja je već primenjena na deljenoj bazi (prod `gf` ili staging `gf_staging`). Svaka promena šeme ide u novu `V<n>__opis.sql`.
- **Nikada** ne piši ne-idempotentnu migraciju: svaka nova Flyway migracija mora biti **idempotentna** (`CREATE TABLE IF NOT EXISTS`, provere kolona/indeksa kroz `information_schema` + `PREPARE`/`EXECUTE`, po uzoru na `V2__onboarding.sql`).
- **Nikada** ne koristi verzije **`V5`** i **`V19`** — obe su trajno prazne/zauzete.
- **Nikada** ne stavljaj nastavnički endpoint pod `/public/**`: host nginx jedino `/api/public/` izuzima od basic-autha, pa je sve pod `/public/**` automatski dostupno na internetu bez basic-autha (i mora biti klasifikovano u `security/PristupMatrica`).
- **Nikada** ne dodaj `@EnableSpringDataWebSupport` (isključuje Spring Boot `DataWebAutoConfiguration` i podešavanja za `Pageable`/`PagedModel`).
- **Nikada** ne prikazuj `Student.stariji` u studentskim ili `/public/**` DTO-ovima (isključivo nastavnička oznaka).

## Rules for every task

### Tehnologije i konfiguracija

- **Java 21**, **Spring Boot 4.1.1**, **Spring Data JPA** + **MySQL 8**, **Flyway** (`spring.jpa.hibernate.ddl-auto=validate` — šemu isključivo poseduje Flyway).
- **Jackson 3** (Boot 4 podrazumevano) sa `spring.jackson.use-jackson2-defaults=true`: čuva Jackson 2 ponašanje na koje se oslanjaju front i testovi (`null` u primitiv postaje `0`, tekst iza JSON-a se ignoriše, Jackson 2 redosled polja). Kada komanda mora strogo odbiti nepoznata polja ili decimale za ceo broj, koristi obrazac iz `PragProlazaCmd` (`@JsonCreator`, `@JsonAnySetter`, `CeoBrojDeserializer`).
- **Lombok**, **MapStruct** i **ModelMapper** (konfigurisan kao STRICT; `*ListItem` DTO-ovi se mapiraju ručno), **Spring Validation**, **Spring AOP**.
- **Spring AI 2.0.1** MCP server (`spring-ai-starter-mcp-server-webmvc`, stateless) za Claude-a; **ArchUnit 1.5.1** testovi čuvaju granicu pristupa MCP alata.
- **Vreme:** uvek koristi ubrizgani `Clock` bean (`LocalDateTime.now(clock)`), nikada sistemsko `LocalDateTime.now()` ni MySQL `now()` u servisima i test fixture-ima (testovi koriste `Clock.fixed` ili pokretni test sat).
- **Greške ne cure:** `ApiExceptionHandler` mapira nečitljiv JSON na 400 `Neispravan format podataka.`, loš parametar na 400, Spring 404/405/415 na njihov status, a neočekivane izuzetke na 500 `Sistemska greška.` (detalj ide samo u log). Logovi nikada ne smeju sadržati tajne, kodove, tokene, mejlove, imena ni lozinke.

### Struktura paketa

```text
src/main/java/tri/novica/gfssystem/
├── advice/          # ApiExceptionHandler
├── config/          # JacksonConfigs, Uživo WebSocket/STOMP, scheduling
├── dto/             # DTO-ovi po oblastima (aktivnost, domaci, grupa, ocenjivanje, onboarding, predavanje, predmet, student, test, pregled, uzivo, banka, cas, raspored, portal, push...)
├── entity/          # JPA entiteti, converter/, view/
├── exceptions/      # Domenski izuzeci (SystemException i podklase)
├── mcp/             # MCP server za Claude-a: core, alati/, servis/, rest/
├── repository/      # Spring Data JPA repozitorijumi i spec/
├── rest/            # Tanki REST kontroleri
├── security/        # SecurityConfig (MCP + glavni lanac), PristupMatrica, sesije, CORS, IdentitetStudenta
├── service/         # Poslovna logika po domenima
├── utility/         # Mapper, Sorting, PageableUtil, Brojaci, IndeksUtil, Telefon, SifraPredmeta...
└── validation/      # Custom validatori (PrijavaPP, BankaPP...)
```

### Konvencije koda i API-ja

- **Imenovanje:** srpski jezik u domenu (`Predmet`, `Grupa`, `Student`, `Predavanje`, `Aktivnost`, `Domaci`, `Test`, `Polaganje`...).
- **DTO sufiksi:** `Info` (lista/kratki prikaz), `Details` (pun prikaz), `Cmd` (ulazne komande), `*ListItem` (redovi pretrage, ručno mapirani), `*Ref` (male ugnježdene reference); pregled/kontrolna tabla u `dto/pregled` su Java `record`-i.
- **Slojevi:** repozitorijumi proširuju Spring Data JPA interfejse; poslovna logika je u `service/`; REST kontroleri su tanki.
- **Lista i pretraga (referenca: `PredavanjeService.pretraga`):**
  - Paginacija: `Pageable` sa podrazumevanih 25 (max 100), `serialization-mode=via-dto` (`PagedModel` -> `{content, page: {size, number, totalElements, totalPages}}`). REST sloj uvek poziva `PageableUtil.proveri(pageable, SORT_POLJA, PODRAZUMEVANI_SORT)` (bela lista polja za sortiranje, tiebreaker `id desc`, 400 `Neispravan parametar: sort.`).
  - Filteri: po jedan `*Filter` record -> JPA `Specification` u `repository/spec/*Specs` (`allOf` null-safe specifikacija), LIKE escapovanje preko `SpecUtil.likeObrazac`. Školska godina `godina=Y` = 1. okt Y – 30. sep Y+1 (`SkolskaGodina`).
  - Brojači bez N+1: zbirni upit po strani vraća `[id, count...]` redove -> `Brojaci.poId` / `Brojaci.mapa(redovi, kolona)`; prazan skup ID-ova nikada ne pogađa bazu.
- **Autorizacija:** svaki novi endpoint mora biti pokriven u `security/PristupMatrica` (i testovima snimka pristupa). Pazi na OSIV isključen za `/public/nalog/**` i `/public/lti/**` (DTO-ovi se grade unutar transakcije servisa).
- **Redosled brava:** uvek poštuj dokumentovani redosled zaključavanja u datoj oblasti (npr. `predmet -> grupa -> varijanta`; `prezentacija -> izvođenje -> slajd/runda`; `predavanje` pre aktivnosti/čekiranja) da izbegneš deadlock.

## Mapa tema

Otvori samo teme relevantne za zadatak koji radiš (nikada nemoj `@`-uvoziti teme):

| Fajl | Kada pročitati |
| --- | --- |
| `docs/agenti/domen-i-api.md` | Pročitaj kad: menjaš domenske entitete, liste/pretrage/pregled, `Student.stariji`, `Predavanje.rb`, šifru predmeta (`Predmet.sifra`) ili prag prolaza testa. |
| `docs/agenti/baza-i-migracije.md` | Pročitaj kad: dodaješ ili proveravaš Flyway migraciju (V1–V39, sledeća V40), pokrećeš lokalni test MySQL/Docker ili proveravaš CI i `flyway-provera.sh`. |
| `docs/agenti/onboarding.md` | Pročitaj kad: radiš na `/public/upis/{token}`, `OnboardingService`, WhatsApp linku grupe, vCard izvozu kontakata, kanonskom indeksu ili E.164 telefonima. |
| `docs/agenti/uzivo.md` | Pročitaj kad: menjaš prezentacije, slajdove (INFO/PITANJE/PLATNO), prelaze, redosled vežbi, PPTX uvoz, medije, `/ws`/`/public/ws` STOMP, autorizaciju ili `StanjeService`. |
| `docs/agenti/uzivo-zadatak-i-bodovanje.md` | Pročitaj kad: radiš na `ZADATAK` slajdu, dodeli varijanti, nivou varijante (`nivo`, V15), `ZadatakRezultatBuilder`, delimičnom bodovanju (`udeo`, V30) ili preoceni odgovora. |
| `docs/agenti/uzivo-rang-moderacija-crtanje.md` | Pročitaj kad: menjaš rang tačnosti (leaderboard), rundu koja se ne računa (V29), moderaciju uživo (sakrij/utišaj/izbaci/oznake, V25) ili crtanje u izvođenju (V28). |
| `docs/agenti/banka-zadataka-model.md` | Pročitaj kad: menjaš grupe zadataka (`grupe_zadataka`), varijante, priloge, JSON šemu `polja`, `BankaPP` ili `OcenaPolja`. |
| `docs/agenti/banka-zadataka-render-i-api.md` | Pročitaj kad: radiš na LaTeX renderu (`LatexDokument`, preambula, `LatexPravila`), `renderuj-sve`/`render-proba`, vrstama medija, redosledu brava, `/banka` REST-u ili `latex-render/` kontejneru. |
| `docs/agenti/mcp-server-i-bezbednost.md` | Pročitaj kad: menjaš MCP server (Spring AI stateless), autentikaciju ključem, `SecurityConfig`/`PristupMatrica` za MCP, ArchUnit testove (`McpOpsegTest`), `McpOmotac`, greške ili budžet. |
| `docs/agenti/mcp-alati-i-sadrzaj.md` | Pročitaj kad: radiš na MCP alatima za varijante, grupe, prezentacije, PNG/SVG renderu za Claude-a, `serija` oznaci, isključenim temama, `McpUploadRest` ili `McpTestKlijent`. |
| `docs/agenti/prijava-i-sesije.md` | Pročitaj kad: menjaš `PristupMatrica`, kolačiće, nastavničku prijavu (`/auth/*`), studentsku prijavu kodom (`/public/nalog/*`), `IdentitetStudenta`, zaključavanje po indeksu, mejl servis ili čišćenje sesija. |
| `docs/agenti/prijava-lti-i-mejlovi.md` | Pročitaj kad: radiš na Moodle LTI 1.3 (`/public/lti/*`, JWKS, CORS), trodelnom indeksu (V16), kodu za diktiranje, izgledu mejlova, mejlu dobrodošlice (V36) ili vokativu imena (V37). |
| `docs/agenti/cekiranje.md` | Pročitaj kad: menjaš QR čekiranje (`/public/nalog/cas`, `/predavanja/{id}/cekiranje`, V17), `CekiranjeToken`, redosled brava na predavanju ili uslov čekiranja za ulazak u Uživo. |
| `docs/agenti/raspored-i-najave.md` | Pročitaj kad: radiš na rasporedu časova, otkazivanju/vraćanju termina, najavama odsustva studenata (`V18`), pragu najava (`MNOGO_NAJAVA`) ili predlogu sledećeg predavanja na kontrolnoj tabli. |
| `docs/agenti/studentski-portal.md` | Pročitaj kad: menjaš studentski portal (`portal/`, V20): `KontekstStudenta`, otvorene teme, prikazane slajdove, vežbanje (`VezbanjeStudenta`), pregled prezentacija, objavu ocena ili podešavanja studenta. |
| `docs/agenti/aplikacija-i-obavestenja.md` | Pročitaj kad: radiš na Web Push pretplatama (VAPID, RFC 8291/8292, `push/`), studentskom zvoncu (`studentska_obavestenja`), podsetnicima ili migraciji V22. |
| `docs/agenti/fajlovi-uz-prezentaciju.md` | Pročitaj kad: menjaš fajlove za studente (`V26`), kodove fajlova na času/MCP-u, pripremu za ispit (`V31`, pravilo b) ili prikaz HTML materijala u pregledaču. |
| `docs/agenti/brza-anketa.md` | Pročitaj kad: radiš na brzim anketama na času (`Anketa`, `AnketaGlas`, šabloni, folderi, V27), glasanju studenata ili push obaveštenjima za ankete. |
| `docs/agenti/online-testovi.md` | Pročitaj kad: menjaš online testove, smene (`test_smene`), nadoknadu zastoja (`otkucaj`, V33), unos rešenja, predaju, ocenjivanje ili migraciju V32. |
| `docs/agenti/zakazivanje-ispita.md` | Pročitaj kad: menjaš ispite i kolokvijume (`/ispiti`, V38), smene, raspored studenata, prijavu na ispit, zahteve za ulaz van smene ili vidljivost pripreme sa tipom testa. |
| `docs/agenti/test-sa-fajlom.md` | Pročitaj kad: menjaš test sa fajlom (test iz Worda): zadatak i prepis, čitač `.docx`, pečat, provere zahteva, žalbe, ponovnu ocenu ili migraciju V39. |
| `docs/agenti/podaci-o-ucenju-dogadjaji.md` | Pročitaj kad: menjaš beleženje događaja učenja (`dogadjaji_ucenja`, V34), `DnevnikUcenja`, `NalogPresretac`, validaciju `detalj`/`uredjaj` ili kill switch `gfs.ucenje.belezi`. |
| `docs/agenti/podaci-o-ucenju-posete-i-vezbanje.md` | Pročitaj kad: radiš na `/public/nalog/poseta` (`PoseteUcenja`, pravilo lanca, ograničenja, spajanje), V34 kolonama u `vezbanja`, `StanjeMaterijalaPosao` ili testovima učenja. |
