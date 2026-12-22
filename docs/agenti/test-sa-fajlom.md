# Test sa fajlom (test iz Worda)
Pročitaj kad: menjaš test sa fajlom (`fajl_zadaci`, `test_fajl_definicije`), čitač `.docx`, pečat, provere zahteva, žalbe ili migraciju V39.

Specifikacija i ugovor: deploy repo `docs/superpowers/specs/2026-12-21-word-test-design.md`. Student preuzme opečaćen `.docx`, radi u Wordu, otpremi i
preda; program ocenjuje zahtev po zahtev sa delimičnim poenima, student se žali na pojedinačan zahtev.

## Model
- Test sa fajlom je online test (`Test.nacin = ONLINE`) sa `fajlZadatakId`; `Test.isFajl()` je jedina oznaka. Smena, ulaz, rok, uređaj, identitet, konzola i
  `Polaganje` su zajednički (`online-testovi.md`). Izvlačenje, odgovori i ispravke ključa su 409 `Test sa fajlom nema zadatke iz banke.`
- **`fajl_zadaci` je predložak, `test_fajl_definicije` je prepis na testu.** Sve što test radi čita prepis. Zadatak se zato menja slobodno; u prepis ulazi
  samo kroz „Oceni ponovo” sa `preuzmiIzZadatka` (isti `rb`, inače 409; početni fajl samo ako nijedan nije izdat).
- `test_predati_fajlovi`: svako otpremanje, važi poslednji `DOCX`. `test_primerak_zahtevi`: jedan red po zahtevu; važeći poeni = ručni pa automatski, naziv i
  najviše poena su u prepisu. `test_zalbe`: jedna po zahtevu.
- Disk (`SkladisteFajlova`, pod `gfs.mediji.dir`): `fajl-zadaci/<id>/<sha256>.docx`, `test-fajlovi/<testId>/<primerakId>/<uuid>`. Upis briše fajl kad se
  transakcija poništi, brisanje ide posle commita. Početni fajl odlazi tek kad ga ne koristi ni zadatak ni ijedan prepis.

## Kod
- `service/fajltest/docx`: `DocxCitac` (nečitljiv fajl je uvek `SystemException`, granice protiv ZIP bombe i DOCTYPE), `DocxPecat` (tri mesta), `DocxDatum`
  (`{DATUM}` u početnom fajlu pri izdavanju postaje datum testa; upisuje se pre pečata, fajl bez oznake ostaje isti).
- `service/fajltest/provera`: `Pregledac` i dvanaest provera (`VrstaProvere`). **Povećaj `Pregledac.VERZIJA` kad izmena menja ocenu istog fajla.** Izuzetak u proveri daje
  `GRESKA_PROVERE` za taj zahtev i nikad ne poništava predaju; takav zahtev i nerešena žalba drže „Završi evidentiranje” na 409.
  Udeo zahteva je ponderisan prosek udela stavki i **ne zaokružuje se na korake** (Novicina odluka `O-5`); poeni zahteva i svaki zbir idu na dve
  decimale (`Pregledac.poeni`, `BodovanjeZadatka.zaokruzi`). Ručni poeni ostaju u koracima od 0,25.
- **Zahtev ima jednu proveru (`provera`, `parametri`) ili `delovi`**: spisak `{provera, tezina, parametri?, stavke?}`. Čitaj ga uvek kroz `Zahtev.sastav()`.
  `stavke` biraju deo stavki provere; ključ stavke u nalazu je tada `<rb dela>.<ključ>`. Nepoznata provera, stavka ili sidro koje proveri fali je
  400 pri uvozu (`Pregledac.proveriSastav`). Stari oblik ostaje ispravan, jer ga nose prepisi na testovima.
- **Jedna greška se oduzima na jednom mestu.** Pogrešan nivo naslova samo u `NASLOVI` (numeracija se poredi sa podelom koju je student napravio), natpis
  u stilu naslova ili pogrešna oznaka samo u stavci `natpis`. Prazni redovi i razmaci se oduzimaju srazmerno početnom fajlu.
- `SADRZAJ.osvezen` vidi samo ono što se vidi bez Worda: broj i tekst naslova i stranu prvog naslova. Ostali brojevi strana se ne ocenjuju.
- `service/fajltest`: `FajlZadatakService`, `OtpremanjeFajla` (prijem i pečat), `OcenjivanjeFajlTesta`, `FajlTestPrikaz` (polje `fajl` u DTO-ima online testa).
- `service/test`: `FajlTestService` (nastavnik, tok), `PregledFajlTestaService` (pregled, ručni poeni, žalbe, ponovna ocena), `PolaganjeFajlTesta` (student).
- Ključevi: nastavnik test pa primerak, student samo primerak; pravljenje testa drži red zadatka.

## Pravila
- Tuđ pečat se uvek odbija; bez pečata po `bezPecata` testa ili dozvoli po studentu. Odbijeno otpremanje je `OdbijenoOtpremanje` (`noRollbackFor`): 409
  ide klijentu, a događaj u `test_dogadjaji` ostaje. Vlasnik tuđeg fajla je samo u tekstu događaja, da se ne zaključavaju dva primerka.
- Ko je čiji fajl otpremio računa samo `FajlTestPrikaz.razmene` (događaji i `pecat_tudji`, u okviru testa): `otpremioTudji` je onaj ko je otpremao,
  `njegovFajlKodDrugog` vlasnik. `pokusajTudjeg` (oba zajedno) je zastareo i briše se kad front pređe. Svoj fajl sa drugog testa nije tuđ.
- Student ne dobija pečat, težinu ni parametre provere. Pre „Pokreni” i ulaska nema uputstva ni fajla. Zahtevi se vide samo kad se vidi i zbir
  (`prikazPoena`) i uz `prikazNetacnih`; svoj predati fajl čim je predat i identitet potvrđen.
- Predati fajlovi su lični podaci: ni ime ni sadržaj fajla ne idu u log.
- Fajl preko 10 MB je 413 (`UploadExceptionHandler`, po putanji); ostali uploadi zadržavaju 400.

## Preko MCP-a
Priprema testa bez pregledača: `mcp/alati/FajlTestAlati` nad fasadom `McpFajlTest` (studenti: `student_na_online_testu` u `OceneAlati`). Tok testa,
pregled, poeni i žalbe nisu u MCP-u.
- **Otpremanje** (`POST /mcp/prilozi`, `namena=zadatak`: definicija `.json`, početni i rešenje `.docx`) drži `OtpremljeniFajlovi` samo u memoriji: nema reda u `mediji`, fajla na disku ni putanje koja ga
  vraća. Id važi 60 minuta i za jedan pokušaj uvoza, i neuspeo; zato dva istovremena poziva ne mogu oba da uvezu. Ukupno najviše 40 MB. Restart ih briše.
- **`uveziOtpremljeno`** odbija ime koje predmet već ima (409, sem arhiviranog); ekran to i dalje dozvoljava. Rešenje se nigde ne čuva,
  a kad ne dobija više poena od početnog fajla uvoz je 400: zamenjeni fajlovi bi studentima dali rešenje.
- **Isti student na dva testa istog datuma** je dozvoljen; `naDrugomTestuIstogDana` ga samo prijavljuje u `upozorenja` MCP odgovora.
- **`ukloniStudenta`** (i na ekranu) je 409 kad student ima otpremljen fajl.
- **`kreirajAkoNePostoji`** odbija isti zadatak, grupu i datum (409), pod ključem zadatka; `iPoredPostojeceg` ide pravo na `kreiraj`.
- **`obrisiNepocet`** briše samo u pripremi i bez predatih fajlova. `TestService.obrisi` ostaje zabranjen u `McpOpsegTest`, jer briše i završen test.

## Testovi
`FajlTestDbTest` (MySQL na 3307, ceo tok), `ProbniTestTest` (rešenje 100, početni najviše 5), `ProvereTest`, `DocxCitacTest`, `DocxPecatTest`,
`DocxDatumTest`, `DefinicijaJsonTest`, `OtpremljeniFajloviTest`, `mcp/FajlTestAlatiDbTest` (MySQL, kroz pravi `/mcp`). Dokumente gradi `GraditeljDocx`. Probni fajlovi i definicija su izlaz generatora
(deploy radni prostor, `.work/word-ispit/generator`): menjaju se tekstovi pa se sva tri fajla prave ponovo. Ako rešenje probnog testa padne ispod 100, popravi proveru, ne test.
