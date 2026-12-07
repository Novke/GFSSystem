# Slajdovi: INFO, PITANJE i ZADATAK (GFS MCP)

`dodaj_slajd` (`serija`, `prezentacijaId`, `posle?`, `slajd`) dodaje jedan slajd: bez `posle` na kraj, sa `posle` (id slajda) odmah iza tog slajda. U ovoj verziji dodaješ samo `INFO`, `PITANJE` i `ZADATAK` (ostalo je 400 `Klod u ovoj verziji dodaje samo INFO, PITANJE i ZADATAK slajdove.`). `slajd` se čita strogo: nepoznat ključ je `Nepoznato polje 'slajd.x'.`, a `null` za `postepeno` ili `tacna` je `Neispravan format podataka.` (izostavi ih ili pošalji true/false). Najviše 200 slajdova po prezentaciji; prezentacija koja se upravo izvodi se ne menja.

Postojeći slajd menjaš sa `izmeni_slajd` (`serija`, `slajdId`, `opis` i samo polja koja se menjaju): izostavljeno ostaje, `null` briše polje koje se sme obrisati. Važe `naslov`, `sadrzaj`, `slikaId` i `postepeno` za INFO, `pitanje` (ceo objekat) za PITANJE, `zadatak` (ceo objekat) za ZADATAK, a `beleske` i `prelaz` za sve. Polje drugog tipa je 400 `Polje 'x' ne važi za slajd tipa T.` Tip slajda se ne menja.

PLATNO menjaš sa `zameni_platno`: pročitaj slajd alatom `slajd`, izmeni ceo dokument `platno` i pošalji ga sa `otisak` iz tog odgovora. Ako je slajd u međuvremenu menjan, dobiješ 409 `Slajd je u međuvremenu izmenjen; pročitaj ga ponovo.` i ništa nije upisano. Crtež bez `potezi` zadržava sačuvane poteze dok su id i veličina isti; inače se prikazuje kao slika i to dobiješ u `upozorenja`.

Zajedničko za sve tipove:
- `beleske` (do 20 000 znakova): beleške za Novicu na konzoli; studenti ih ne vide.
- `prelaz` (opciono): `{"efekat": "FADE" | "GURANJE" | "BRISANJE", "smer": "LEVO" | "DESNO" | "GORE" | "DOLE", "trajanjeMs": 100-5000}`; FADE nema smer, bez smera je DESNO, bez trajanja 500 ms.
- Slika: fajl otpremi iz Bash-a sa `gfs-mcp-upload <gfs|gfs-staging> <fajl> --slika --serija <serija>` (PNG, JPEG, GIF ili WebP, do 10 MB, vrsta `SLIKA`), pa njen `medijId` stavi u `slikaId` slajda (INFO) ili pitanja (PITANJE). Prilog zadatka iz banke (`PRILOG_*`) nije slika za slajd.

## INFO
- `naslov` (do 300 znakova), `sadrzaj` (Markdown, do 20 000), `slikaId`; potrebno je bar jedno od ta tri.
- `postepeno: true`: stavke liste se pojavljuju jedna po jedna, na klik. Stavka je red koji, bez uvlačenja, počinje sa `- `, `* `, `+ `, `1. ` ili `1) `; svaka stavka je jedan korak.
- Slika u Markdown-u sme biti samo medij vrste `SLIKA` otpremljen u GFS, i to tačno u ovom obliku, u jednom redu i bez naslova pod navodnicima: `![opis](api/public/mediji/<medijId>)`. Spoljni URL, putanja sa `/` na početku, referentni oblik (`![a][r]` sa `[r]: url`) i slika u bloku koda su 400 `Slika u tekstu mora biti otpremljena u GFS.`; u tekstu sa slikom ne piši ni `[nešto]:`. Običan link `[tekst](https://...)` je dozvoljen.
- INFO ne čita formule: `$` je tamo običan znak. Formulu na INFO slajdu napiši rečima, stavi je na sliku ili prebaci na PITANJE.

## PITANJE
`pitanje`: `tip`, `tekst` (obavezan, do 2 000 znakova, Markdown sa formulama), `slikaId?`, `vremeSekunde?` (5-600; bez njega nema odbrojavanja i pitanje zatvara Novica) i polja po tipu:

| Tip | Polja i pravila |
|---|---|
| `JEDAN_TACAN` | `opcije` 2-6 (`tekst` 1-300 znakova, `tacna`), tačno jedna tačna |
| `VISE_TACNIH` | `opcije` 2-6, bar jedna tačna; boduje se delimično: (tačni izabrani − pogrešni izabrani) / broj tačnih, najmanje 0; na tabli i telefonu piše „Može biti više tačnih“. U seriji pitanja ponekad daj `VISE_TACNIH` sa samo jednim tačnim, da natpis ne odaje da ih ima više. |
| `ANKETA` | `opcije` 2-6, nema tačnih (`tacna` se zanemaruje) |
| `TACNO_NETACNO` | tačno dve `opcije`: prva je "Tačno", druga "Netačno" (tekst postavlja server), tačno jedna tačna |
| `KRATAK_TEKST` | `prihvatljiviOdgovori` do 20, svaki do 100 znakova (poređenje bez velikih slova, dijakritika i razmaka, ćirilica kao latinica); `tekstPrikaz` `OBLAK` (podrazumevano) ili `LISTA`; bez prihvatljivih nema tačnog odgovora |
| `BROJ` | `brojTacno`, `brojOdstupanje` >= 0 (podrazumevano 0), `odstupanjeTip` `APSOLUTNO` ili `PROCENAT`, `jedinica` do 30 znakova; bez `brojTacno` nema tačnog odgovora; student sme zarez ili tačku |
| `SKALA` | student bira 1-5; `skalaMinOznaka` i `skalaMaxOznaka` do 60 znakova; nema tačnog |

Polja koja ne važe za tip server briše.

## ZADATAK
Zadatak slajd na času: svaki student na telefonu dobija svoju nasumičnu varijantu iz grupe banke, upisuje odgovor po poljima grupe, a projektor posle pokazuje rezultate po varijanti i rešenje.
- `zadatak` (obavezan za `ZADATAK`): `{"grupaId": 3, "vremeSekunde": 120, "brojVarijanti": 4, "nivo": 1}`. `grupaId` je grupa iz banke **istog predmeta**, namene `PREDAVANJE` (list ili unutrašnji čvor: tada se izvlači naizmenično iz njegovih listova); inače `Grupa mora biti iz banke ovog predmeta, namena Predavanja.`, a nepostojeća `Grupa zadataka nije pronađena.`.
- `brojVarijanti` (1-50, opciono): koliko različitih zadataka ide u salu; bez njega idu sve aktivne. Novica ga menja i u konzoli pre otvaranja, pa ga ne pogađaj: ako ne zna, izostavi ga.
- `nivo` (1-3, opciono): svi studenti u rundi dobijaju varijante tog nivoa; bez njega se izvlači iz svih nivoa. Za "daj jedan lakši pa jedan teži" napravi dva ZADATAK slajda iste grupe sa `nivo` 1 i 3. Novica nivo menja i u konzoli pre otvaranja. Odgovor nosi `brojAktivnihPoNivou` (tri broja, za nivo 1, 2 i 3); kad izabrani nivo nema aktivnih varijanti, upozorenje je npr. `Nema aktivnih varijanti nivoa ★★★; odobri nacrte ili izaberi drugi nivo.` (nivo u porukama je napisan zvezdicama)
- `vremeSekunde` (5-600, opciono): tajmer za odgovor; bez njega nema tajmera.
- Studenti dobijaju samo **aktivne** varijante (odobrene, sa uspešnim renderom). Nacrti se ne izvlače: slajd nad grupom bez aktivnih varijanti javlja upozorenje i na času se ne otvara (409). Zato na kraju uvek reci Novici koje grupe mora da odobri pre časa (`/banka/pregled`).
- Odgovor `dodaj_slajd` nosi `slajd.zadatak` sa `putanja`, `brojAktivnih`, `brojVarijanti` i `upozorenja`. **Pročitaj `upozorenja` i javi ih Novici** rečima: `Tema je isključena.`, `Grupa nema aktivnih varijanti; odobri nacrte u banci pre časa.`, `Isključene podgrupe se ne izvlače: …`. Upozorenje nije greška: slajd je dodat.
- Bez `naslov`, `sadrzaj`, `pitanje` i `slikaId`: tekst zadatka dolazi iz varijante.

## Fajlovi za studente uz prezentaciju
- Fajl (DOCX, XLSX, PPTX, PDF, ZIP ili HTML, do 10 MB, najviše 30 po prezentaciji) student preuzima sa telefona na času: kratak kod (`gfs.trif.rs/f/<kod>`) stoji u konzoli, a na tabli samo na slajdu koji ima svoj fajl i, za fajlove uz celu prezentaciju, na prijavi i prvom slajdu (nastavnik ga tasterom K pokaže bilo kad), a spisak nosi fajlove uz prikazane slajdove i one uz celu prezentaciju. Fajl uz slajd se pojavi tek kad se slajd prikaže.
- Tok: otpremi fajl iz Bash-a sa `gfs-mcp-upload <gfs|gfs-staging> <fajl> --fajl --serija <serija>` (`POST /mcp/prilozi` sa `namena=fajl`, vrsta `FAJL_PREZENTACIJE`), pa `dodaj_fajl` (`serija`, `prezentacijaId`, `medijId`, `slajdId?`, `naziv?`). Bez `slajdId` fajl ide uz celu prezentaciju. Medij druge vrste ili već vezan je 409.
- HTML (`.html` ili `.htm`) je materijal za čitanje (skripta, „Kako se radi” sa koracima na klik): posle časa student ga otvara u nalogu (predmet → Materijali) i čita bez preuzimanja; na času i kodom sa table se samo preuzima. Mora biti **jedan samostalan fajl**: UTF-8, počinje sa `<!doctype html>` ili `<html>`, sav CSS i JS ugrađen u fajl, slike kao `data:` ili ugrađen SVG. Prikazuje se u peskovniku: JS radi, ali spoljni fontovi, slike, video, `fetch`, kolačići, `localStorage`, forme i linkovi na druge sajtove ne rade. Drugi sadržaj sa ekstenzijom `.html` je 400.
- `fajlovi_prezentacije` (`prezentacijaId`) daje spisak, `izmeni_fajl` (`serija`, `fajlId`, `naziv`, `slajdId` ili null) menja ime i slajd, `obrisi_fajl` (`serija`, `fajlId`) briše fajl i medij. Za razliku od slajdova, fajlovi se smeju menjati i dok se prezentacija izvodi. `prezentacija` nosi `brojFajlova` po slajdu.
- Priprema za ispit: `izmeni_prezentaciju` sa `ispit` (npr. `1. kolokvijum`) i opciono `ispitDatum` (`YYYY-MM-DD`) čini da se fajlovi prezentacije odmah vide u nalogu svim studentima predmeta (Materijali → Ispiti), i pre nego što je puštena; slajdovi i dalje tek posle izvođenja sa grupom, a `ispit: null` vraća obično pravilo.

## Formule `$…$`
- Važe u tekstu pitanja i u tekstu opcija (ne u INFO, beleškama, prihvatljivim odgovorima, jedinici ni oznakama skale) i crtaju se na projektoru i na telefonu. Unutra je LaTeX matematika: `\frac{a}{b}`, `x^2`, `\sqrt{2}`, `1011_{(2)}`.
- Pravila: posle `$` koji otvara ne sme razmak; unutra nema novog reda ni drugog `$`; pre `$` koji zatvara nema razmaka ni `\`; odmah posle `$` koji zatvara ne sme cifra. `$` odmah posle cifre ne otvara formulu (`5$` je iznos, pa ni `2$x$` nije formula; piši `2 $x$`). `\$` je uvek znak dolara, a `$$...$$` ne postoji.
- Najviše 50 formula u jednom tekstu; ostale ostaju kao izvorni tekst.

## Primeri `slajd`
Svaki primer je vrednost argumenta `slajd` u `dodaj_slajd`. `medijId` u slici je primer; pravi daje `gfs-mcp-upload --slika`.

```json
{
  "tip": "ZADATAK",
  "zadatak": {"grupaId": 3, "vremeSekunde": 120, "brojVarijanti": 4, "nivo": 2},
  "beleske": "Posle Vežbe 1: pretvaranje 2 → 10."
}
```

```json
{
  "tip": "INFO",
  "naslov": "Pozicioni brojni sistemi",
  "sadrzaj": "Vrednost cifre zavisi od njenog mesta:\n\n- osnova 2: cifre 0 i 1\n- osnova 8: cifre 0 do 7\n- osnova 16: cifre 0 do 9 i A do F\n\n![Tablica stepena dvojke](api/public/mediji/0b6f2c1e-5a7d-4e3b-9c1a-2f8d4e6a7b90)",
  "beleske": "Pitati zašto je heksadekadni zgodan za bajtove.",
  "postepeno": true
}
```

```json
{
  "tip": "PITANJE",
  "pitanje": {
    "tip": "JEDAN_TACAN",
    "tekst": "Koliko je $1011_{(2)}$ u dekadnom sistemu?",
    "vremeSekunde": 30,
    "opcije": [{"tekst": "9", "tacna": false}, {"tekst": "11", "tacna": true}, {"tekst": "13", "tacna": false}]
  }
}
```

```json
{
  "tip": "PITANJE",
  "pitanje": {
    "tip": "VISE_TACNIH",
    "tekst": "Koji zapisi su ispravni heksadekadni brojevi?",
    "opcije": [{"tekst": "1F", "tacna": true}, {"tekst": "G2", "tacna": false}, {"tekst": "A0", "tacna": true}]
  }
}
```

```json
{
  "tip": "PITANJE",
  "pitanje": {
    "tip": "ANKETA",
    "tekst": "Koji sistem vam je najteži?",
    "opcije": [{"tekst": "binarni"}, {"tekst": "oktalni"}, {"tekst": "heksadekadni"}]
  }
}
```

```json
{
  "tip": "PITANJE",
  "pitanje": {
    "tip": "TACNO_NETACNO",
    "tekst": "Svaki paran binarni broj se završava cifrom 0.",
    "opcije": [{"tekst": "Tačno", "tacna": true}, {"tekst": "Netačno", "tacna": false}]
  }
}
```

```json
{
  "tip": "PITANJE",
  "pitanje": {
    "tip": "KRATAK_TEKST",
    "tekst": "Kako se zove brojni sistem sa osnovom 16?",
    "prihvatljiviOdgovori": ["heksadekadni", "heksadecimalni"],
    "tekstPrikaz": "LISTA"
  }
}
```

```json
{
  "tip": "PITANJE",
  "pitanje": {
    "tip": "BROJ",
    "tekst": "Koliko je najmanje bitova potrebno za broj $255$?",
    "vremeSekunde": 45,
    "brojTacno": 8,
    "brojOdstupanje": 0,
    "odstupanjeTip": "APSOLUTNO"
  }
}
```

```json
{
  "tip": "PITANJE",
  "pitanje": {
    "tip": "SKALA",
    "tekst": "Koliko vam je jasno pretvaranje 10 → 2?",
    "skalaMinOznaka": "nimalo",
    "skalaMaxOznaka": "potpuno"
  }
}
```
