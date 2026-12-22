package tri.novica.gfssystem.mcp.servis;

import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tri.novica.gfssystem.dto.domaci.CreateUradjenDomaciCmd;
import tri.novica.gfssystem.dto.domaci.DomaciDetails;
import tri.novica.gfssystem.dto.domaci.DomaciFilter;
import tri.novica.gfssystem.dto.ocenjivanje.GetOceneCmd;
import tri.novica.gfssystem.dto.ocenjivanje.KoeficijentTipTestaCmd;
import tri.novica.gfssystem.dto.ocenjivanje.KoeficijentiInfo;
import tri.novica.gfssystem.dto.ocenjivanje.MaxPoeniStudentaNaTestuInfo;
import tri.novica.gfssystem.dto.ocenjivanje.RezultatiStudentaInfo;
import tri.novica.gfssystem.dto.ocenjivanje.SaveKoeficijentiCmd;
import tri.novica.gfssystem.dto.portal.ObjavaOcenaInfo;
import tri.novica.gfssystem.dto.student.StudentInfo;
import tri.novica.gfssystem.dto.test.EvidentirajPolaganjeCmd;
import tri.novica.gfssystem.dto.test.PragProlazaCmd;
import tri.novica.gfssystem.dto.test.TestDetails;
import tri.novica.gfssystem.dto.test.TestFilter;
import tri.novica.gfssystem.dto.test.TestPolaganjeInfo;
import tri.novica.gfssystem.dto.test.online.GrupaIzbora;
import tri.novica.gfssystem.dto.test.online.IspravkaCmd;
import tri.novica.gfssystem.dto.test.online.IspravkaTesta;
import tri.novica.gfssystem.dto.test.online.KonzolaTesta;
import tri.novica.gfssystem.dto.test.online.NapomenaCmd;
import tri.novica.gfssystem.dto.test.online.ObjavaCmd;
import tri.novica.gfssystem.dto.test.online.OdgovoriTesta;
import tri.novica.gfssystem.dto.test.online.OnlineTest;
import tri.novica.gfssystem.dto.test.online.PrepisivaoCmd;
import tri.novica.gfssystem.dto.test.online.PrimerakNastavnika;
import tri.novica.gfssystem.dto.test.online.ProduziCmd;
import tri.novica.gfssystem.dto.test.online.RezultatiTesta;
import tri.novica.gfssystem.dto.test.online.RucniPoeniCmd;
import tri.novica.gfssystem.dto.test.online.StudentIdCmd;
import tri.novica.gfssystem.dto.test.online.StudentKonzole;
import tri.novica.gfssystem.dto.test.online.StudentRezultata;
import tri.novica.gfssystem.dto.test.online.VarijantaOdgovora;
import tri.novica.gfssystem.dto.test.online.ZadatakIzbora;
import tri.novica.gfssystem.dto.test.online.ZadatakPrimerka;
import tri.novica.gfssystem.entity.TestGrupa;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.service.DomaciService;
import tri.novica.gfssystem.service.OcenjivanjeService;
import tri.novica.gfssystem.service.TestService;
import tri.novica.gfssystem.service.portal.ObjavaOcenaServis;
import tri.novica.gfssystem.service.test.OnlineTestService;
import tri.novica.gfssystem.service.test.RezultatiOnlineTesta;
import tri.novica.gfssystem.service.test.SablonTestaService;
import tri.novica.gfssystem.utility.Serija;
import tri.novica.gfssystem.utility.Utility;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Fasada: domaći, testovi (i online), predlozi i objava ocena za Kloda (spec "MCP: sve što i nastavnik" 4.3). Zove iste
 * metode servisa sa istim argumentima kao REST ({@code DomaciRest}, {@code TestRest}, {@code OnlineTestRest},
 * {@code SablonTestaRest}, {@code OcenjivanjeRest}, {@code ObjavaOcenaRest}); provere koje REST radi kroz {@code @Valid}
 * radi ovde, istim porukama. Lični podaci (spec 2): svaka javna metoda koja vraća podatke o studentima vraća JSON
 * stablo iz kog su {@link #LICNA} polja uklonjena na svakoj dubini, a predlozi ocena idu kroz {@link McpPredlogOcene}. Id-jevi SVG-ova (javni URL-ovi rešenja) ne izlaze iz online testa. Veliki spiskovi su po
 * stranama ({@link McpStranaDela}). Pravljenje i brisanje testova i domaćih, tok online testa (ulaz, pokreni, završi),
 * izvlačenje i računari ostaju u aplikaciji; test sa fajlom pravi {@link McpFajlTest}.
 */
@Service
public class McpOcene {

    /** Domaćih i testova po strani pretrage (kao u aplikaciji). */
    static final int PO_STRANI = 25;
    /** Studenata po strani konzole i rezultata online testa. */
    static final int STUDENATA_PO_STRANI = 25;
    /** Varijanti po strani pregleda po odgovorima. */
    static final int VARIJANTI_PO_STRANI = 5;
    /** Studenata po strani predloga ocena. */
    static final int PREDLOGA_PO_STRANI = 40;
    /** Najviše poslednjih događaja primerka u odgovoru. */
    static final int DOGADJAJA = 100;

    /** Polja koja nijedan odgovor ne nosi, ni ugnježdeno. */
    static final List<String> LICNA = List.of("email", "brojTelefona", "datumRodjenja", "opstina", "token");

    private static final Sort PO_DATUMU = Sort.by(Sort.Order.desc("datum"), Sort.Order.desc("id"));

    private final DomaciService domaci;
    private final TestService testovi;
    private final OnlineTestService online;
    private final RezultatiOnlineTesta rezultati;
    private final SablonTestaService sabloni;
    private final OcenjivanjeService ocenjivanje;
    private final ObjavaOcenaServis objavaOcena;
    private final JsonMapper json;

    public McpOcene(DomaciService domaci, TestService testovi, OnlineTestService online, RezultatiOnlineTesta rezultati,
                    SablonTestaService sabloni, OcenjivanjeService ocenjivanje, ObjavaOcenaServis objavaOcena,
                    JsonMapper json) {
        this.domaci = domaci;
        this.testovi = testovi;
        this.online = online;
        this.rezultati = rezultati;
        this.sabloni = sabloni;
        this.ocenjivanje = ocenjivanje;
        this.objavaOcena = objavaOcena;
        this.json = json;
    }

    // ---------------------------------------------------------------- domaći

    /** Sa {@code domaciId} jedan domaći sa evidencijom po studentu; bez njega strana pretrage (najnoviji prvi). */
    public JsonNode domaci(Long domaciId, DomaciFilter filter, int strana) {
        return bezLicnih(domaciDto(domaciId, filter, strana));
    }

    private Object domaciDto(Long domaciId, DomaciFilter filter, int strana) {
        if (domaciId != null) {
            return domaci.getDomaci(domaciId);
        }
        return McpStrana.iz(domaci.pretraga(filter, McpStrana.zahtev(strana, PO_STRANI, PO_DATUMU)));
    }

    /** Upis urađenog domaćeg studenta (isto što i {@code POST /domaci/evidentiraj}); postojeći upis se menja. */
    public JsonNode evidentirajDomaci(Long domaciId, Long studentId, Integer bodovi, String napomene,
                                           Boolean prepisivanje, String serija) {
        return bezLicnih(evidentirajDomaciDto(domaciId, studentId, bodovi, napomene, prepisivanje, serija));
    }

    private DomaciDetails evidentirajDomaciDto(Long domaciId, Long studentId, Integer bodovi, String napomene,
                                           Boolean prepisivanje, String serija) {
        Serija.proveri(serija);
        obavezan(domaciId, "domaciId");
        obavezan(studentId, "studentId");
        obavezan(bodovi, "bodovi");
        if (bodovi < 0) {
            throw new SystemException("Bodovi ne mogu biti negativni", HttpStatus.BAD_REQUEST);
        }
        if (bodovi > 10) {
            throw new SystemException("Max 10 bodova je dozvoljeno", HttpStatus.BAD_REQUEST);
        }
        CreateUradjenDomaciCmd cmd = new CreateUradjenDomaciCmd();
        cmd.setDomaciId(domaciId);
        cmd.setStudentId(studentId);
        cmd.setBodovi(bodovi);
        cmd.setNapomene(napomene);
        cmd.setPrepisivanje(Boolean.TRUE.equals(prepisivanje));
        return domaci.dodajEvidentaciju(cmd);
    }

    // ---------------------------------------------------------------- testovi

    /** Sa {@code testId} jedan test sa polaganjima (bez kontakt podataka); bez njega strana pretrage (najnoviji prvi). */
    public JsonNode testovi(Long testId, TestFilter filter, int strana) {
        return bezLicnih(testoviDto(testId, filter, strana));
    }

    private Object testoviDto(Long testId, TestFilter filter, int strana) {
        if (testId != null) {
            return testovi.findById(testId);
        }
        return McpStrana.iz(testovi.pretraga(filter, McpStrana.zahtev(strana, PO_STRANI, PO_DATUMU)));
    }

    /**
     * Poeni i "prepisivao" jednog polaganja testa na papiru. Student koji još nije na testu se prvo dodaje (kao
     * {@code POST /test/{id}/polaganje} u aplikaciji); bez {@code grupa} važi grupa njegovog polaganja, a kad je nema, jedina
     * grupa testa.
     */
    public JsonNode evidentirajTest(Long testId, Long studentId, TestGrupa grupa, Double poeni, Boolean prepisivao,
                                       String napomene, String serija) {
        return bezLicnih(evidentirajTestDto(testId, studentId, grupa, poeni, prepisivao, napomene, serija));
    }

    private TestDetails evidentirajTestDto(Long testId, Long studentId, TestGrupa grupa, Double poeni, Boolean prepisivao,
                                       String napomene, String serija) {
        Serija.proveri(serija);
        obavezan(testId, "testId");
        if (studentId == null) {
            throw new SystemException("Nije odabran student!", HttpStatus.BAD_REQUEST);
        }
        if (poeni == null) {
            throw new SystemException("Nisu postavljeni ostvareni poeni!", HttpStatus.BAD_REQUEST);
        }
        if (!Double.isFinite(poeni) || poeni < 0) {
            throw new SystemException("Neispravan parametar: poeni.", HttpStatus.BAD_REQUEST);
        }
        TestDetails test = testovi.findById(testId);
        TestPolaganjeInfo postojece = test.getPolaganja() == null ? null : test.getPolaganja().stream()
                .filter(p -> p.getStudent() != null && studentId.equals(p.getStudent().getId()))
                .findFirst().orElse(null);
        TestGrupa g = grupa;
        if (g == null && postojece != null) {
            g = postojece.getGrupa();
        }
        if (g == null) {
            Set<TestGrupa> grupe = test.getGrupe() == null ? Set.of() : test.getGrupe();
            if (grupe.size() != 1) {
                throw new SystemException("Nije odabrana grupa! Test ima grupe "
                        + grupe.stream().map(Enum::name).sorted().collect(Collectors.joining(", ")) + ".",
                        HttpStatus.BAD_REQUEST);
            }
            g = grupe.iterator().next();
        }
        if (postojece == null) {
            testovi.dodajIspitanika(testId, studentId);
        }
        EvidentirajPolaganjeCmd cmd = new EvidentirajPolaganjeCmd(studentId, g, poeni,
                Boolean.TRUE.equals(prepisivao), napomene);
        return testovi.evidentirajIspitanika(cmd, testId);
    }

    /** Prag prolaza testa u poenima; {@code bezPraga = true} ga uklanja. */
    public JsonNode pragProlaza(Long testId, Integer prag, Boolean bezPraga, String serija) {
        return bezLicnih(pragProlazaDto(testId, prag, bezPraga, serija));
    }

    private TestDetails pragProlazaDto(Long testId, Integer prag, Boolean bezPraga, String serija) {
        Serija.proveri(serija);
        obavezan(testId, "testId");
        if (prag == null && !Boolean.TRUE.equals(bezPraga)) {
            throw new SystemException("Pošalji pragProlaza, ili bezPraga: true da se prag ukloni.", HttpStatus.BAD_REQUEST);
        }
        if (prag != null && Boolean.TRUE.equals(bezPraga)) {
            throw new SystemException("Pošalji ili pragProlaza ili bezPraga, ne oba.", HttpStatus.BAD_REQUEST);
        }
        if (prag != null && prag < 0) {
            throw new SystemException("Prag prolaza mora biti između 0 i maksimalnog broja poena.", HttpStatus.BAD_REQUEST);
        }
        return testovi.postaviPragProlaza(testId, new PragProlazaCmd(prag));
    }

    // ---------------------------------------------------------------- online test: čitanje

    /**
     * Deo online testa. KONZOLA i REZULTATI su po {@value #STUDENATA_PO_STRANI} studenata, ODGOVORI po
     * {@value #VARIJANTI_PO_STRANI} varijanti (filter {@code rb} = redni broj zadatka, {@code varijantaId}).
     */
    public JsonNode onlineTest(Long testId, DeoOnlineTesta deo, Long primerakId, Integer rb, Long varijantaId, int strana) {
        return bezLicnih(onlineTestDto(testId, deo, primerakId, rb, varijantaId, strana));
    }

    private Object onlineTestDto(Long testId, DeoOnlineTesta deo, Long primerakId, Integer rb, Long varijantaId, int strana) {
        obavezan(testId, "testId");
        obavezan(deo, "deo");
        return switch (deo) {
            case TEST -> bezSvg(online.online(testId));
            case KONZOLA -> {
                KonzolaTesta k = online.konzola(testId);
                List<StudentKonzole> s = strana(k.studenti(), strana, STUDENATA_PO_STRANI);
                yield new McpStranaDela<>(konzolaSa(k, s), strana, brojStrana(k.studenti().size(), STUDENATA_PO_STRANI),
                        k.studenti().size());
            }
            case REZULTATI -> {
                RezultatiTesta r = rezultati.rezultati(testId);
                List<StudentRezultata> s = strana(r.studenti(), strana, STUDENATA_PO_STRANI);
                yield new McpStranaDela<>(new RezultatiTesta(r.testId(), r.maxPoena(), r.pragProlaza(), r.stavke(), s),
                        strana, brojStrana(r.studenti().size(), STUDENATA_PO_STRANI), r.studenti().size());
            }
            case ODGOVORI -> {
                OdgovoriTesta o = rezultati.odgovori(testId);
                List<VarijantaOdgovora> sve = o.varijante().stream()
                        .filter(v -> rb == null || v.stavkaRb() == rb)
                        .filter(v -> varijantaId == null || varijantaId.equals(v.varijantaId()))
                        .toList();
                List<VarijantaOdgovora> s = strana(sve, strana, VARIJANTI_PO_STRANI);
                yield new McpStranaDela<>(odgovoriSa(o, s), strana, brojStrana(sve.size(), VARIJANTI_PO_STRANI), sve.size());
            }
            case PRIMERAK -> primerak(rezultati.primerak(testId, obavezan(primerakId, "primerakId")));
        };
    }

    /** Sa {@code sablonId} jedan šablon sa stavkama; inače šabloni predmeta ({@code arhivirani} = arhivirani umesto aktivnih). */
    public Object sabloniTesta(Long predmetId, Long sablonId, Boolean arhivirani) {
        if (sablonId != null) {
            return sabloni.detalji(sablonId);
        }
        return sabloni.spisak(obavezan(predmetId, "predmetId"), Boolean.TRUE.equals(arhivirani));
    }

    // ---------------------------------------------------------------- online test: upisi

    /**
     * Ručni poeni zadatka, ispravka ključa ili vraćanje ispravke. Ispravke vraćaju pregled po odgovorima samo za varijantu
     * na koju se odnose (i sve važeće ispravke testa).
     */
    public JsonNode ocenaOnlineTesta(Long testId, RadnjaOceneTesta radnja, McpOcenaOnline a, String serija) {
        return bezLicnih(ocenaOnlineTestaDto(testId, radnja, a, serija));
    }

    private Object ocenaOnlineTestaDto(Long testId, RadnjaOceneTesta radnja, McpOcenaOnline a, String serija) {
        Serija.proveri(serija);
        obavezan(testId, "testId");
        obavezan(radnja, "radnja");
        McpOcenaOnline x = a == null ? new McpOcenaOnline(null, null, null, null, null, null, null, null, null) : a;
        return switch (radnja) {
            case RUCNI_POENI -> {
                obavezan(x.zadatakId(), "zadatakId");
                boolean ponisti = Boolean.TRUE.equals(x.ponistiRucne());
                if (x.poeni() == null && !ponisti) {
                    throw new SystemException("Pošalji poeni, ili ponistiRucne: true da se ručna vrednost obriše.",
                            HttpStatus.BAD_REQUEST);
                }
                if (x.poeni() != null && ponisti) {
                    throw new SystemException("Pošalji ili poeni ili ponistiRucne, ne oba.", HttpStatus.BAD_REQUEST);
                }
                yield primerak(rezultati.rucniPoeni(testId, x.zadatakId(), new RucniPoeniCmd(x.poeni(), x.napomena())));
            }
            case ISPRAVKA -> {
                OdgovoriTesta o = rezultati.ispravi(testId, new IspravkaCmd(x.varijantaId(), x.polje(), x.vrsta(),
                        x.vrednost()));
                yield odgovoriZaVarijantu(o, x.varijantaId());
            }
            case VRATI_ISPRAVKU -> {
                Long ispravkaId = obavezan(x.ispravkaId(), "ispravkaId");
                Long varijanta = rezultati.odgovori(testId).ispravke().stream()
                        .filter(i -> ispravkaId.equals(i.id())).map(IspravkaTesta::varijantaId).findFirst().orElse(null);
                OdgovoriTesta o = rezultati.vratiIspravku(testId, ispravkaId);
                yield odgovoriZaVarijantu(o, varijanta);
            }
        };
    }

    /**
     * Dodaje studenta na online test (i dok traje) ili ga uklanja (samo u pripremi). Vraća test kao deo TEST, uz upozorenje kad je
     * dodati student istog datuma i na drugom testu.
     */
    public JsonNode studentNaTestu(Long testId, Long studentId, RadnjaStudentaTesta radnja, String serija) {
        Serija.proveri(serija);
        obavezan(testId, "testId");
        obavezan(studentId, "studentId");
        OnlineTest t = switch (obavezan(radnja, "radnja")) {
            case DODAJ -> online.dodajStudenta(testId, new StudentIdCmd(studentId));
            case UKLONI -> online.ukloniStudenta(testId, studentId);
        };
        JsonNode n = bezLicnih(bezSvg(t));
        if (radnja == RadnjaStudentaTesta.DODAJ && n.path("upozorenja") instanceof ArrayNode upozorenja) {
            online.naDrugomTestuIstogDana(testId, studentId).forEach(upozorenja::add);
        }
        return n;
    }

    /** Objava rezultata testa studentima ({@code tacni} = i tačni odgovori i rešenja) ili povlačenje objave. */
    public McpObjavaTesta objavaTesta(Long testId, Boolean objavi, Boolean tacni, String serija) {
        Serija.proveri(serija);
        obavezan(testId, "testId");
        obavezan(objavi, "objavi");
        if (objavi) {
            boolean saTacnim = Boolean.TRUE.equals(tacni);
            rezultati.objavi(testId, new ObjavaCmd(saTacnim));
            return new McpObjavaTesta(testId, true, saTacnim);
        }
        rezultati.povuciObjavu(testId);
        return new McpObjavaTesta(testId, false, false);
    }

    /**
     * Radnja konzole živog online testa. Vraća konzolu: sa {@code primerakId} samo red tog primerka, inače prvu stranu
     * studenata.
     */
    public JsonNode konzolaOnlineTesta(Long testId, RadnjaKonzoleTesta radnja, Long primerakId,
                                                          Integer minuti, String napomena, Boolean prepisivao,
                                                          String serija) {
        return bezLicnih(konzolaOnlineTestaDto(testId, radnja, primerakId, minuti, napomena, prepisivao, serija));
    }

    private McpStranaDela<KonzolaTesta> konzolaOnlineTestaDto(Long testId, RadnjaKonzoleTesta radnja, Long primerakId,
                                                          Integer minuti, String napomena, Boolean prepisivao,
                                                          String serija) {
        Serija.proveri(serija);
        obavezan(testId, "testId");
        obavezan(radnja, "radnja");
        KonzolaTesta k = switch (radnja) {
            case PRODUZI -> online.produzi(testId, new ProduziCmd(obavezan(minuti, "minuti"), primerakId));
            case VRATI -> online.vrati(testId, obavezan(primerakId, "primerakId"));
            case PONISTI -> online.ponisti(testId, obavezan(primerakId, "primerakId"), new NapomenaCmd(napomena));
            case PREPISIVAO -> online.prepisivao(testId, obavezan(primerakId, "primerakId"),
                    new PrepisivaoCmd(obavezan(prepisivao, "prepisivao")));
        };
        List<StudentKonzole> s = primerakId != null
                ? k.studenti().stream().filter(r -> primerakId.equals(r.primerakId())).toList()
                : strana(k.studenti(), 1, STUDENATA_PO_STRANI);
        int brojStrana = primerakId != null ? 1 : brojStrana(k.studenti().size(), STUDENATA_PO_STRANI);
        return new McpStranaDela<>(konzolaSa(k, s), 1, brojStrana, k.studenti().size());
    }

    // ---------------------------------------------------------------- ocene

    /** KOEFICIJENTI predmeta, PREDLOZI ocena grupe po {@value #PREDLOGA_PO_STRANI} studenata (po indeksu) ili stanje OBJAVA. */
    public JsonNode ocene(Long predmetId, DeoOcena deo, Long grupaId, int strana) {
        return bezLicnih(oceneDto(predmetId, deo, grupaId, strana));
    }

    private Object oceneDto(Long predmetId, DeoOcena deo, Long grupaId, int strana) {
        obavezan(predmetId, "predmetId");
        obavezan(deo, "deo");
        return switch (deo) {
            case KOEFICIJENTI -> ocenjivanje.getKoeficijenti(predmetId);
            case PREDLOZI -> {
                List<McpPredlogOcene> svi = ocenjivanje.getRezultati(predmetId, new GetOceneCmd(obavezan(grupaId, "grupaId")))
                        .stream().map(McpOcene::predlog)
                        .sorted(Comparator.comparingInt((McpPredlogOcene p) -> Utility.index2int(p.indeks() == null ? "" : p.indeks()))
                                .thenComparing(McpPredlogOcene::godina)
                                .thenComparing(p -> p.studentId() == null ? 0L : p.studentId()))
                        .toList();
                yield new McpStranaDela<>(strana(svi, strana, PREDLOGA_PO_STRANI), strana,
                        brojStrana(svi.size(), PREDLOGA_PO_STRANI), svi.size());
            }
            case OBJAVA -> objavaOcena.stanje(predmetId, obavezan(grupaId, "grupaId"));
        };
    }

    /**
     * Koeficijenti ocenjivanja predmeta, cela zamena (isto što i {@code POST /ocenjivanje/predmet/{id}/koeficijenti}):
     * tip testa koji nije na spisku ispada iz ocene.
     */
    public KoeficijentiInfo koeficijentiOcenjivanja(Long predmetId, SaveKoeficijentiCmd cmd, String serija) {
        Serija.proveri(serija);
        obavezan(predmetId, "predmetId");
        obavezan(cmd, "koeficijenti");
        obavezan(cmd.getKoefPrisustvo(), "koefPrisustvo");
        obavezan(cmd.getKoefZadatak(), "koefZadatak");
        obavezan(cmd.getKoefZvezdica(), "koefZvezdica");
        obavezan(cmd.getDomaciFlat(), "domaciFlat");
        obavezan(cmd.getDomaciVarijansa(), "domaciVarijansa");
        obavezan(cmd.getKoristiMaxRezultat(), "koristiMaxRezultat");
        obavezan(cmd.getPrikaziZbirno(), "prikaziZbirno");
        obavezan(cmd.getKoeficijentiTipova(), "koeficijentiTipova");
        for (KoeficijentTipTestaCmd t : cmd.getKoeficijentiTipova()) {
            if (t == null || t.getTipTestaId() == null) {
                throw new SystemException("Neispravan parametar: koeficijentiTipova.tipTestaId.", HttpStatus.BAD_REQUEST);
            }
        }
        return ocenjivanje.saveKoeficijenti(predmetId, cmd);
    }

    /** Objava (ili ponovna objava, nov snimak) ili povlačenje predloga ocena grupe studentima. */
    public ObjavaOcenaInfo objavaOcena(Long predmetId, Long grupaId, Boolean objavi, String serija) {
        Serija.proveri(serija);
        obavezan(predmetId, "predmetId");
        obavezan(grupaId, "grupaId");
        obavezan(objavi, "objavi");
        return objavi ? objavaOcena.objavi(predmetId, grupaId) : objavaOcena.povuci(predmetId, grupaId);
    }

    // ---------------------------------------------------------------- pomoćno

    /**
     * DTO kao JSON stablo bez ličnih podataka (spec 2): {@link #LICNA} se briše na svakoj dubini, pa ni {@code StudentInfo}
     * ugnježden u bilo kom DTO-u (ni budući) ne iznosi kontakt studenta.
     */
    private JsonNode bezLicnih(Object dto) {
        JsonNode n = json.valueToTree(dto);
        ocisti(n);
        return n;
    }

    private static void ocisti(JsonNode n) {
        if (n instanceof ObjectNode o) {
            o.remove(LICNA);
        }
        if (n.isContainer()) {
            for (JsonNode dete : n.values()) {
                ocisti(dete);
            }
        }
    }

    private static McpPredlogOcene predlog(RezultatiStudentaInfo r) {
        StudentInfo s = r.getStudentInfo() == null ? new StudentInfo() : r.getStudentInfo();
        List<McpPredlogOcene.PoeniTipa> testovi = r.getRezultati() == null ? List.of() : r.getRezultati().stream()
                .filter(Objects::nonNull)
                .map(McpOcene::poeniTipa)
                .toList();
        return new McpPredlogOcene(s.getId(), s.getIme(), s.getPrezime(), s.getIndeks(), s.getGodina(), s.isStariji(),
                testovi, r.getPoeniDomaci(), r.getPoeniAktivnost(), r.getPoeniPredispitne(), r.getUkupno(),
                r.getPredlogOcene());
    }

    private static McpPredlogOcene.PoeniTipa poeniTipa(MaxPoeniStudentaNaTestuInfo m) {
        return new McpPredlogOcene.PoeniTipa(m.getTipTesta() == null ? null : m.getTipTesta().getId(),
                m.getTipTesta() == null ? null : m.getTipTesta().getNaziv(), m.getOstvarenoPoena());
    }

    /** Izbor bez SVG-ova, polja i ključa (ključ daje ODGOVORI), da test sa mnogo varijanti stane u odgovor. */
    private static OnlineTest bezSvg(OnlineTest t) {
        List<GrupaIzbora> izbor = t.izbor() == null ? null : t.izbor().stream()
                .map(g -> new GrupaIzbora(g.grupaTesta(), g.studenata(), g.zadaci() == null ? null : g.zadaci().stream()
                        .map(z -> new ZadatakIzbora(z.stavkaId(), z.mesto(), z.varijantaId(), z.tipId(), z.tip(), z.nivo(),
                                null, null, null, null, z.maxPoena(), z.studenata()))
                        .toList()))
                .toList();
        return new OnlineTest(t.testId(), t.tipTesta(), t.predmetId(), t.predmet(), t.grupaId(), t.grupa(), t.datum(),
                t.stanje(), t.rezim(), t.brojGrupa(), t.trajanjeMin(), t.maxPoena(), t.pragProlaza(), t.pregledan(),
                t.objavljeno(), t.objavaTacni(), t.sablonId(), t.smena(), t.serverVremeMs(), t.stavke(), izbor, t.studenti(),
                t.upozorenja(), t.samoRacunar(), t.potvrdaIdentiteta(), t.prikazPoena(), t.prikazNetacnih(), t.fajl());
    }

    private static McpPrimerakTesta primerak(PrimerakNastavnika p) {
        List<ZadatakPrimerka> zadaci = p.zadaci() == null ? null : p.zadaci().stream()
                .map(z -> new ZadatakPrimerka(z.zadatakId(), z.rb(), z.naziv(), z.tip(), z.nivo(), z.varijantaId(), null,
                        null, z.polja(), z.odgovori(), z.uneto(), z.ocena(), z.maxPoena(), z.autoPoeni(), z.rucniPoeni(),
                        z.poeni(), z.napomena(), z.sacuvano()))
                .toList();
        int brojDogadjaja = p.dogadjaji() == null ? 0 : p.dogadjaji().size();
        var dogadjaji = p.dogadjaji() == null ? null
                : p.dogadjaji().subList(Math.max(0, brojDogadjaja - DOGADJAJA), brojDogadjaja);
        return new McpPrimerakTesta(new PrimerakNastavnika(p.primerakId(), p.studentId(), p.ime(), p.prezime(), p.indeks(),
                p.grupaTesta(), p.stanje(), p.usao(), p.predato(), p.nacinPredaje(), p.poeni(), p.maxPoena(), zadaci,
                dogadjaji == null ? null : List.copyOf(dogadjaji)), brojDogadjaja);
    }

    private static KonzolaTesta konzolaSa(KonzolaTesta k, List<StudentKonzole> studenti) {
        return new KonzolaTesta(k.testId(), k.stanje(), k.smena(), k.serverVremeMs(), k.maxPoena(), k.usli(), k.predalo(),
                k.ukupno(), studenti, k.potvrdaIdentiteta(), k.cekajuPotvrdu(), k.trajanjeMin(), k.najkasnijiRokMs(), k.fajl());
    }

    /** Varijante bez SVG-ova; ispravke samo za varijante na strani. */
    private static OdgovoriTesta odgovoriSa(OdgovoriTesta o, List<VarijantaOdgovora> varijante) {
        Set<Long> ids = varijante.stream().map(VarijantaOdgovora::varijantaId).collect(Collectors.toSet());
        return new OdgovoriTesta(varijante.stream().map(McpOcene::bezSvg).toList(),
                o.ispravke().stream().filter(i -> ids.contains(i.varijantaId())).toList());
    }

    /** Posle ispravke: samo ta varijanta (bez SVG-ova) i sve važeće ispravke testa. */
    private static OdgovoriTesta odgovoriZaVarijantu(OdgovoriTesta o, Long varijantaId) {
        Predicate<VarijantaOdgovora> ta = v -> varijantaId != null && varijantaId.equals(v.varijantaId());
        return new OdgovoriTesta(o.varijante().stream().filter(ta).map(McpOcene::bezSvg).toList(), o.ispravke());
    }

    private static VarijantaOdgovora bezSvg(VarijantaOdgovora v) {
        return new VarijantaOdgovora(v.varijantaId(), v.stavkaRb(), v.naziv(), v.tip(), v.nivo(), v.grupeTesta(), null, null,
                v.primeraka(), v.polja());
    }

    private static <T> List<T> strana(List<T> sve, int strana, int velicina) {
        if (strana < 1) {
            throw new SystemException("Neispravan parametar: strana.", HttpStatus.BAD_REQUEST);
        }
        long od = (long) (strana - 1) * velicina;
        if (od >= sve.size()) {
            return List.of();
        }
        return List.copyOf(sve.subList((int) od, (int) Math.min(sve.size(), od + velicina)));
    }

    private static int brojStrana(int ukupno, int velicina) {
        return (ukupno + velicina - 1) / velicina;
    }

    private static <T> T obavezan(T vrednost, String ime) {
        if (vrednost == null) {
            throw new SystemException("Neispravan parametar: " + ime + ".", HttpStatus.BAD_REQUEST);
        }
        return vrednost;
    }
}
