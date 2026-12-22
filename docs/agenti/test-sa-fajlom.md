# Test sa fajlom (test iz Worda)
Pročitaj kad: menjaš test sa fajlom (`fajl_zadaci`, `test_fajl_definicije`), čitač `.docx`, pečat, provere zahteva, žalbe ili migraciju V38.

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
- `service/fajltest/docx`: `DocxCitac` (nečitljiv fajl je uvek `SystemException`, granice protiv ZIP bombe i DOCTYPE), `DocxPecat` (tri mesta).
- `service/fajltest/provera`: `Pregledac` i deset provera. **Povećaj `Pregledac.VERZIJA` kad izmena menja ocenu istog fajla.** Izuzetak u proveri daje
  `GRESKA_PROVERE` za taj zahtev i nikad ne poništava predaju; takav zahtev i nerešena žalba drže „Završi evidentiranje” na 409.
  Udeo zahteva je ponderisan prosek udela stavki i **ne zaokružuje se na korake** (Novicina odluka `O-5`); poeni zahteva i svaki zbir idu na dve
  decimale (`Pregledac.poeni`, `BodovanjeZadatka.zaokruzi`). Ručni poeni ostaju u koracima od 0,25.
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

## Testovi
`FajlTestDbTest` (MySQL na 3307, ceo tok), `ProbniTestTest` (rešenje 100, početni najviše 5), `ProvereTest`, `DocxCitacTest`, `DocxPecatTest`,
`DefinicijaJsonTest`. Dokumente gradi `GraditeljDocx`. Ako rešenje probnog testa padne ispod 100, popravi proveru, ne test.
