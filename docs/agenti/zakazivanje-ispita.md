# Zakazivanje ispita (V38)
Pročitaj kad: menjaš ispite i kolokvijume (`/ispiti`), smene, raspored studenata, prijavu na ispit, zahteve za ulaz van smene (`/public/nalog/ispiti/ulaz`) ili vidljivost pripreme sa tipom testa.

## Šta je ispit

Ispit (`ispiti`) je zakazan događaj jedne grupe iz jednog predmeta: datum, mesto, 1-4 testa (`ispit_testovi`: tip testa, šablon, trajanje) i 1-6
smena (`ispit_smene`). Spisak studenata (`ispit_studenti`, `ispit_student_testovi`) kaže ko polaže koji test i u kojoj smeni. Iz njega se prave
online testovi, jedan po paru smena × test, sa `testovi.ispit_smena_id` i `ispit_test_id`.
Spec, ugovor API-ja i odluke su u deploy repou: `docs/superpowers/specs/2026-12-17-zakazivanje-ispita-design.md`,
`docs/superpowers/plans/2026-12-17-zakazivanje-ispita.md` i `docs/odluke/rezovi/T13.md`.

Tok: nacrt → `najavi` → (prijava studenata) → `rasporedi` → `objavi-raspored` → `pripremi-testove` → na dan ispita `otvori-ulaz` po smeni.
Stanje (`StanjeIspita`) se računa u `IspitPravila.stanje`, ne čuva se.

## Paket `ispit`

| Klasa (`service/ispit`) | Uloga |
|---|---|
| `IspitPravila` | Čista pravila bez baze: provera komande, raspored po smenama, trenutna smena, stanje, poruke koje su ugovor sa frontom. |
| `IspitService` | Sve radnje nastavnika. `pisi` radi izmenu i redove zvona u jednoj `READ_COMMITTED` transakciji, a mejl i push idu posle commit-a. |
| `IspitPremestanje` | Primerci studenta prate red spiska kad su testovi pripremljeni. |
| `IspitKandidati` | Jedino pravilo ko sme na ispit: grupa ispita, `stariji`, ili starija generacija koja je bila na predavanju. |
| `IspitCekanje` | Jedino pravilo da li student čeka ulaz, i usklađivanje otvorenog zahteva sa tim. |
| `IspitZahteviService` | `ulaz` (računar studenta), „Pusti”, „Odbij”. |
| `IspitStudentService` | Nalog studenta: spisak, prijava, odjava. |
| `IspitObavestavanje` | Zvono u transakciji, mejl i push posle nje. |

REST je `rest/ispit/IspitRest` (`/ispiti/**`, ADMIN) i `IspitiPublicRest` (`/public/nalog/ispiti*`, STUDENT). Sesija računara (`RACUNAR`) sme samo
`GET /public/nalog/ispiti/ulaz`.

## Pravila koja se lako pokvare

- **Redosled brava:** red ispita → zahtev → red spiska → testovi po rastućem id-u → primerci. Ništa ne zaključava ispit posle testa.
- **Spisak je izvor istine.** Studenta u test ispita dodaje i uklanja samo spisak; `OnlineTestService.dodajStudenta`/`ukloniStudenta` direktno je
  409 `Test je deo ispita; studente menjaj na ispitu.`
- **Uklanja se samo primerak u stanju DODELJEN.** Ko je ušao u bilo koji test ispita ne premešta se: 409 `Student je već radio test ovog ispita.`
- **Priprema testova je idempotentna** po paru smena × test. Posle nje su testovi i vremena smena zaključani; kapacitet i mesto nisu.
- **Test dodat posle najave** na ispit bez prijave polaže ceo spisak; uz prijavu ga student bira sam. Brisanje testa bez kog bi neko ostao bez
  ijednog je 409 `Neki studenti polažu samo taj test; prvo im promeni testove.`
- **Student nikad ne vidi** grupu testa, tuđa imena ni broj prijavljenih, a svoju smenu tek posle objave rasporeda.

## Ulaz samo u svoju smenu

Trenutna smena je ona čiji je bar jedan test otvoren, a nije završen; kad ih je više, ona čiji je početak poslednji prošao, inače najranija.
Računar pita `GET /public/nalog/ispiti/ulaz` na nekoliko sekundi. Ko sme na ispit, a nije u trenutnoj smeni, dobija telo umesto 204 i time pravi
zahtev (`ispit_zahtevi`, `CEKA`), uz obaveštenje nastavniku `ULAZ_VAN_SMENE:<zahtevId>`.

- **Zahtev prati trenutnu smenu.** Svako čitanje je upisuje, a `pusti` je računa iznova pod bravom: student ulazi u smenu koja sada prima, a
  kad nijedna ne prima 409 `Ulaz u smenu je zatvoren.` U pauzi između smena zahtev ostaje otvoren.
- **`ZATVOREN`** je stanje zahteva koji više nema šta da čeka: student je ručno premešten, otvorena je njegova smena, uklonjen je, a ne sme na
  ispit, ili je ispit otkazan. Svaka izmena spiska posle sebe zove `IspitCekanje.uskladiZahtev` (otkazivanje `zatvoriSve`).
- **Provera bez brave je samo prečica.** Pre pravljenja zahteva `ulaz` zaključa ispit, očisti persistence context i odlučuje iznova; bez toga „Pusti”
  koje prođe između provere i brave ostavi nov, lažan zahtev (`IspitTokIT.pustiIzmedjuProvereIBraveNePraviNovZahtev`).
- Posle `ODBIJEN` nov zahtev nastaje tek posle 2 minuta. `CiscenjePrijave` odbija zahteve od prethodnih dana i briše starije od 180 dana.
- Poznato: kad u trenutnoj smeni nema testa koji pušteni student polaže, premešten je, a primerak dobija tek ponovnom pripremom testova.

## Obaveštenja

Vrste zvona i push-a su `ISPIT_NAJAVA`, `ISPIT_PROMENA`, `ISPIT_SMENA`, `ISPIT_OTKAZAN`, ključ `ISPIT_<VRSTA>:<ispitId>:<n>` (svaka vest je nov
red). Push ima prekidač `podesavanja_studenta.push_ispiti`; zvono nema. Najava sa prijavom ide svima koji smeju da se prijave, bez prijave spisku.
Promena datuma ili mesta ide celom spisku, promena vremena ili mesta smene posle objave samo toj smeni. `PodsetnikPosao` dan ranije stavlja ispit
ispred časova. Push nastavniku nema ime studenta.

## Priprema vidljiva kad je ispit zakazan

`prezentacije.ispit_tip_testa_id` veže pripremu za tip testa. Bez tipa se vidi odmah, sa tipom tek kad je ispit tog predmeta i tipa najavljen za
grupu studenta, i ostaje vidljiva posle njega; otkazan ispit se ne računa. Uslov je na jednom mestu,
`FajlPrezentacijeRepository.PRIPREMA_VIDLJIVA`, a datum daje `DATUM_ZAKAZANOG`. Vidi i `docs/agenti/fajlovi-uz-prezentaciju.md`.

## MCP

`IspitiAlati` i `McpIspiti`: `ispiti`, `sacuvaj_ispit`, `najavi_ispit`, `rasporedi_ispit`, `objavi_raspored_ispita`, `premesti_na_ispitu`. Svi upisi
osim `rasporedi_ispit` traže karticu potvrde. Priprema testova, otvaranje ulaza, zahtevi, otkazivanje i brisanje su samo u aplikaciji.

## Migracija i vraćanje

`V38__ispiti.sql` je aditivna i idempotentna. Starija slika radi nad novom šemom, ali ne zna nove vrste obaveštenja: pri vraćanju preko V38 obrisati
redove `obavestenja` sa vrstom `ULAZ_VAN_SMENE` i `studentska_obavestenja` sa vrstama `ISPIT_*` (uputstvo je u komentaru migracije).

## Testovi

`IspitPravilaTest` (čista pravila), `IspitTokIT` (ceo tok nad bazom, trka, sesije telefona i računara, čišćenje, podsetnik, vidljivost pripreme) i
`IspitiAlatiDbTest` (MCP). Sat je `RasporedSatConfig.Sat`, a datumi su u 2032. da poslovi ne dohvate tuđe podatke.
