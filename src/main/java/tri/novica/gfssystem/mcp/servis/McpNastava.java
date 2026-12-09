package tri.novica.gfssystem.mcp.servis;

import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tri.novica.gfssystem.dto.predavanje.PredavanjeAktivnostInfo;
import tri.novica.gfssystem.dto.predavanje.PredavanjeFilter;
import tri.novica.gfssystem.dto.predavanje.StartPredavanjeCmd;
import tri.novica.gfssystem.dto.prijava.ObavestenjeInfo;
import tri.novica.gfssystem.dto.raspored.NajavaInfo;
import tri.novica.gfssystem.dto.raspored.PromenaTerminaOdgovor;
import tri.novica.gfssystem.dto.raspored.RasporedCmd;
import tri.novica.gfssystem.dto.raspored.TerminCmd;
import tri.novica.gfssystem.dto.raspored.TerminInfo;
import tri.novica.gfssystem.dto.uzivo.IzvodjenjeInfo;
import tri.novica.gfssystem.dto.uzivo.IzvodjenjeRezultati;
import tri.novica.gfssystem.dto.uzivo.RangStavka;
import tri.novica.gfssystem.dto.uzivo.RezultatPitanja;
import tri.novica.gfssystem.entity.TipAktivnosti;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.service.PredavanjeService;
import tri.novica.gfssystem.service.PregledService;
import tri.novica.gfssystem.service.portal.StatistikaVezbanja;
import tri.novica.gfssystem.service.portal.TemeZaVezbanje;
import tri.novica.gfssystem.service.prijava.ObavestenjeServis;
import tri.novica.gfssystem.service.raspored.RasporedService;
import tri.novica.gfssystem.service.raspored.TerminService;
import tri.novica.gfssystem.service.uzivo.IzvodjenjeService;
import tri.novica.gfssystem.service.uzivo.RangTacnostiService;
import tri.novica.gfssystem.utility.Serija;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Fasada: nastava za Kloda (spec "MCP: sve što i nastavnik" 4.2): predavanja i aktivnosti na njima, raspored i termini,
 * kontrolna tabla, obaveštenja, globalna pretraga, vežbanje i rezultati izvođenja. Zove iste metode servisa sa istim
 * argumentima kao REST kontroleri ({@code PredavanjeRest}, {@code RasporedRest}, {@code PregledRest},
 * {@code ObavestenjeRest}, {@code StatistikaVezbanjaRest}, {@code TemeZaVezbanjeRest}, {@code IzvodjenjeRest}).
 *
 * <p>Lični podaci (spec 2): svaki odgovor ide kroz {@link #cist}, pa nijedan ne nosi {@link #ZABRANJENA_POLJA} (mejl, telefon,
 * datum rođenja, opštinu, token) ni ugnježdeno; razlozi najava odsustva idu samo uz {@code razlozi = true}, a IP adresa iz
 * podataka obaveštenja nikad.
 */
@Service
public class McpNastava {

    /** Polja koja nijedan odgovor nastave ne nosi, ni ugnježdeno. */
    static final List<String> ZABRANJENA_POLJA = List.of("email", "brojTelefona", "datumRodjenja", "opstina", "token");
    static final int PREDAVANJA_PO_STRANI = 25;
    static final int TERMINA_PO_STRANI = 10;
    static final int OBAVESTENJA_PO_STRANI = 25;
    static final int PITANJA_PO_STRANI = 5;
    /** Isto kao {@code PredavanjeService.PODRAZUMEVANI_SORT} (polje servisa fasada ne čita). */
    static final Sort SORT_PREDAVANJA = Sort.by(Sort.Order.desc("datum"), Sort.Order.desc("rb"));

    /** Deo predavanja: prisustvo i aktivnosti, ili rang tačnosti svih izvođenja predavanja. */
    public enum DeoPredavanja { DETALJI, RANG }

    /** Aktivnost na predavanju, kao pločica u aplikaciji (prisutan, zadatak, zadatak sa zvezdicom). */
    public enum VrstaAktivnosti { PRISUSTVO, ZADATAK, ZVEZDICA }

    /** Otkazivanje ili vraćanje termina rasporeda. */
    public enum RadnjaTermina { OTKAZI, VRATI }

    /** Deo pregleda nastave. */
    public enum DeoPregleda { KONTROLNA_TABLA, OBAVESTENJA }

    /** Radnja nad obaveštenjem nastavnika. */
    public enum RadnjaObavestenja { PROCITANO, RESENO }

    /** Deo pregleda izvođenja. */
    public enum DeoIzvodjenja { REZULTATI, RANG }

    /** Rezultati izvođenja sa pitanjima po stranama; rang-lista takmičenja samo na prvoj strani. */
    public record McpRezultatiIzvodjenja(IzvodjenjeInfo izvodjenje, boolean takmicenje, List<RangStavka> rangLista,
                                         McpStrana<RezultatPitanja> pitanja) {
    }

    private final PredavanjeService predavanja;
    private final RangTacnostiService rang;
    private final RasporedService rasporedi;
    private final TerminService termini;
    private final PregledService pregled;
    private final ObavestenjeServis obavestenja;
    private final StatistikaVezbanja statistika;
    private final TemeZaVezbanje teme;
    private final IzvodjenjeService izvodjenja;
    private final JsonMapper json;

    public McpNastava(PredavanjeService predavanja, RangTacnostiService rang, RasporedService rasporedi,
                      TerminService termini, PregledService pregled, ObavestenjeServis obavestenja,
                      StatistikaVezbanja statistika, TemeZaVezbanje teme, IzvodjenjeService izvodjenja,
                      JsonMapper json) {
        this.predavanja = predavanja;
        this.rang = rang;
        this.rasporedi = rasporedi;
        this.termini = termini;
        this.pregled = pregled;
        this.obavestenja = obavestenja;
        this.statistika = statistika;
        this.teme = teme;
        this.izvodjenja = izvodjenja;
        this.json = json;
    }

    // ---------------------------------------------------------------- predavanja

    /** Pretraga predavanja (svi filteri opcioni), najnovija prva, 25 po strani. */
    public JsonNode predavanja(Long predmetId, Long grupaId, Integer godina, Boolean zavrseno,
                                                    String q, Integer strana) {
        PredavanjeFilter f = new PredavanjeFilter(predmetId, grupaId, godina, zavrseno, q, null, null);
        return cist(McpStrana.iz(predavanja.pretraga(f, McpStrana.zahtev(strana(strana), PREDAVANJA_PO_STRANI, SORT_PREDAVANJA))));
    }

    /** Jedno predavanje: {@code DETALJI} (podrazumevano) ili {@code RANG}. */
    public JsonNode predavanje(Long id, DeoPredavanja deo) {
        Long pid = obavezan(id, "predavanjeId");
        return cist(deo == DeoPredavanja.RANG ? rang.zaPredavanje(pid) : predavanja.findById(pid));
    }

    /** Novo predavanje grupe i predmeta sa današnjim datumom i sledećim rednim brojem grupe. */
    public JsonNode zapocniPredavanje(Long predmetId, Long grupaId, String serija) {
        Serija.proveri(serija);
        return cist(predavanja.startPredavanje(new StartPredavanjeCmd(obavezan(predmetId, "predmetId"),
                obavezan(grupaId, "grupaId"))));
    }

    /** Završava predavanje (QR čekiranja prestaje da važi, otvorene ankete se zatvaraju). */
    public JsonNode zavrsiPredavanje(Long id, String serija) {
        Serija.proveri(serija);
        return cist(predavanja.zavrsiPredavanje(obavezan(id, "predavanjeId")));
    }

    /**
     * Aktivnost studenta kao klik na pločicu u aplikaciji: dodavanje zadatka ili zvezdice odsutnom studentu prvo upisuje
     * prisustvo; uklanjanje zadatka ili zvezdice vraća na samo prisustvo ({@code skloniZadatak}), a uklanjanje prisustva
     * briše celu aktivnost.
     */
    public JsonNode aktivnost(Long predavanjeId, Long studentId, VrstaAktivnosti vrsta, Boolean ukloni,
                                       String serija) {
        Serija.proveri(serija);
        Long p = obavezan(predavanjeId, "predavanjeId");
        Long s = obavezan(studentId, "studentId");
        if (vrsta == null) {
            throw new SystemException("Neispravan parametar: vrsta.", HttpStatus.BAD_REQUEST);
        }
        boolean brisanje = Boolean.TRUE.equals(ukloni);
        if (vrsta == VrstaAktivnosti.PRISUSTVO) {
            return cist(brisanje ? predavanja.skloniPrisutnog(p, s) : predavanja.dodajPrisutnog(p, s));
        }
        List<PredavanjeAktivnostInfo> aktivnosti = predavanja.findById(p).getAktivnosti();
        TipAktivnosti trenutno = aktivnosti == null ? null : aktivnosti.stream()
                .filter(a -> a.getStudent() != null && s.equals(a.getStudent().getId()))
                .map(PredavanjeAktivnostInfo::getTip).filter(Objects::nonNull).findFirst().orElse(null);
        TipAktivnosti tip = vrsta == VrstaAktivnosti.ZADATAK ? TipAktivnosti.ZADATAK : TipAktivnosti.SA_ZVEZDICOM;
        if (brisanje) {
            if (trenutno != tip) {
                throw new SystemException(vrsta == VrstaAktivnosti.ZADATAK
                        ? "Student nema zadatak na ovom predavanju." : "Student nema zvezdicu na ovom predavanju.",
                        HttpStatus.CONFLICT);
            }
            return cist(predavanja.skloniZadatak(p, s));
        }
        if (trenutno == null) {
            predavanja.dodajPrisutnog(p, s);
        }
        return cist(tip == TipAktivnosti.ZADATAK ? predavanja.dodajZadatak(p, s) : predavanja.dodajZadatakSaZvezdicom(p, s));
    }

    // ---------------------------------------------------------------- raspored

    /** Bez {@code id} spisak perioda, sa {@code id} jedan period sa stavkama. */
    public JsonNode rasporedi(Long id) {
        return cist(id == null ? rasporedi.lista() : rasporedi.detalj(id));
    }

    /**
     * Termini svih perioda od {@code od} (null = danas) narednih {@code dana} (1-120, null = 28), 10 po strani. Imena onih
     * koji su najavili odsustvo ostaju; razlozi samo uz {@code razlozi = true}.
     */
    public JsonNode termini(String od, Integer dana, Boolean razlozi, Integer strana) {
        List<TerminInfo> svi = termini.termini(datum(od, "od"), dana);
        boolean saRazlozima = Boolean.TRUE.equals(razlozi);
        return cist(stranica(svi.stream().map(t -> saRazlozima ? t : bezRazloga(t)).toList(), strana, TERMINA_PO_STRANI));
    }

    /** Bez {@code id} nov period, sa {@code id} cela zamena postojećeg (izostavljene stavke se brišu). */
    public JsonNode sacuvajRaspored(Long id, RasporedCmd cmd, String serija) {
        Serija.proveri(serija);
        if (cmd == null) {
            throw new SystemException("Neispravan parametar: raspored.", HttpStatus.BAD_REQUEST);
        }
        return cist(id == null ? rasporedi.kreiraj(cmd) : rasporedi.izmeni(id, cmd));
    }

    /** Otkazuje ili vraća termin; u odgovoru termin bez razloga najava. */
    public JsonNode promeniTermin(RadnjaTermina radnja, Long stavkaId, String datum, String napomena,
                                               Boolean posaljiMejl, String serija) {
        Serija.proveri(serija);
        if (radnja == null) {
            throw new SystemException("Neispravan parametar: radnja.", HttpStatus.BAD_REQUEST);
        }
        LocalDate dan = datum(datum, "datum");
        if (dan == null) {
            throw new SystemException("Neispravan parametar: datum.", HttpStatus.BAD_REQUEST);
        }
        TerminCmd cmd = new TerminCmd(obavezan(stavkaId, "stavkaId"), dan, napomena, posaljiMejl);
        PromenaTerminaOdgovor o = radnja == RadnjaTermina.OTKAZI ? termini.otkazi(cmd) : termini.vrati(cmd);
        return cist(new PromenaTerminaOdgovor(o.termin() == null ? null : bezRazloga(o.termin()), o.obavesteno(),
                o.neposlato(), o.pushPoslato()));
    }

    // ---------------------------------------------------------------- pregled, pretraga, obaveštenja

    /** {@code KONTROLNA_TABLA} (podrazumevano) ili {@code OBAVESTENJA} (25 po strani, bez IP adrese u podacima). */
    public JsonNode pregled(DeoPregleda deo, Boolean samoOtvorena, Integer strana) {
        if (deo != DeoPregleda.OBAVESTENJA) {
            return cist(pregled.kontrolnaTabla());
        }
        McpStrana<ObavestenjeInfo> s = McpStrana.iz(obavestenja.lista(samoOtvorena == null || samoOtvorena,
                McpStrana.zahtev(strana(strana), OBAVESTENJA_PO_STRANI)));
        return cist(new McpStrana<>(s.stavke().stream().map(McpNastava::bezIp).toList(), s.strana(), s.brojStrana(), s.ukupno()));
    }

    /** Globalna pretraga (Ctrl+K), do 5 po vrsti; studenti bez mejla i telefona. */
    public JsonNode pretraga(String q) {
        return cist(pregled.pretraga(q));
    }

    /** Označava obaveštenje pročitanim ili rešenim (ponovljeno ne menja vreme). */
    public void obavestenje(Long id, RadnjaObavestenja radnja, String serija) {
        Serija.proveri(serija);
        Long oid = obavezan(id, "id");
        if (radnja == null) {
            throw new SystemException("Neispravan parametar: radnja.", HttpStatus.BAD_REQUEST);
        }
        if (radnja == RadnjaObavestenja.RESENO) {
            obavestenja.reseno(oid);
        } else {
            obavestenja.procitano(oid);
        }
    }

    // ---------------------------------------------------------------- vežbanje i izvođenja

    /**
     * Tačno jedno od dva: {@code predmetId} (sa opcionim {@code grupaId}, {@code od}, {@code doDatuma}) daje zbirnu
     * statistiku vežbanja po tipu, a {@code grupaZadatakaId} stanje teme banke po grupi studenata.
     */
    public JsonNode vezbanje(Long predmetId, Long grupaId, String od, String doDatuma, Long grupaZadatakaId) {
        if ((predmetId == null) == (grupaZadatakaId == null)) {
            throw new SystemException("Pošalji tačno jedno: predmetId (statistika) ili grupaZadatakaId (gde je tema otvorena).",
                    HttpStatus.BAD_REQUEST);
        }
        if (grupaZadatakaId != null) {
            return cist(teme.otvoreno(grupaZadatakaId));
        }
        return cist(statistika.statistika(predmetId, grupaId, datum(od, "od"), datum(doDatuma, "doDatuma")));
    }

    /** Otvara (RUCNO) ili zatvara (briše zapise čvora i podstabla) temu banke za grupu studenata. */
    public JsonNode otvoriZaVezbanje(Long grupaZadatakaId, Long grupaStudenataId, Boolean otvori,
                                                  String serija) {
        Serija.proveri(serija);
        Long tema = obavezan(grupaZadatakaId, "grupaZadatakaId");
        Long grupa = obavezan(grupaStudenataId, "grupaStudenataId");
        if (otvori == null) {
            throw new SystemException("Neispravan parametar: otvori.", HttpStatus.BAD_REQUEST);
        }
        return cist(otvori ? teme.otvori(tema, grupa) : teme.zatvori(tema, grupa));
    }

    /** {@code REZULTATI} (podrazumevano; pitanja po 5 na strani, rang-lista takmičenja na prvoj) ili {@code RANG}. */
    public JsonNode izvodjenje(Long id, DeoIzvodjenja deo, Integer strana) {
        Long iid = obavezan(id, "izvodjenjeId");
        if (deo == DeoIzvodjenja.RANG) {
            return cist(rang.zaIzvodjenje(iid));
        }
        IzvodjenjeRezultati r = izvodjenja.rezultati(iid);
        McpStrana<RezultatPitanja> pitanja = stranica(r.pitanja() == null ? List.of() : r.pitanja(), strana,
                PITANJA_PO_STRANI);
        return cist(new McpRezultatiIzvodjenja(r.izvodjenje(), r.takmicenje(),
                pitanja.strana() == 1 ? r.rangLista() : null, pitanja));
    }

    // ---------------------------------------------------------------- pomoćno

    /**
     * Odgovor kao JSON stablo bez ličnih podataka i tokena, na bilo kojoj dubini: DTO-ovi nastave nose ugnježdene
     * studente (i otvorene tokene upisa), pa se polja brišu iz stabla, ne po DTO-u.
     */
    private JsonNode cist(Object dto) {
        JsonNode stablo = json.valueToTree(dto);
        ocisti(stablo);
        return stablo;
    }

    private static void ocisti(JsonNode n) {
        if (n instanceof ObjectNode o) {
            o.remove(ZABRANJENA_POLJA);
        }
        if (n != null && n.isContainer()) {
            for (JsonNode dete : n.values()) {
                ocisti(dete);
            }
        }
    }

    private static TerminInfo bezRazloga(TerminInfo t) {
        List<NajavaInfo> najave = t.najave() == null ? null : t.najave().stream()
                .map(n -> new NajavaInfo(n.studentId(), n.ime(), n.prezime(), n.indeks(), n.godina(), null, n.vreme()))
                .toList();
        return new TerminInfo(t.stavkaId(), t.rasporedId(), t.datum(), t.pocetak(), t.kraj(), t.predmet(), t.grupa(),
                t.otkazan(), t.napomena(), t.poceo(), t.brojNajava(), t.prag(), najave, t.predavanjeId());
    }

    private static ObavestenjeInfo bezIp(ObavestenjeInfo o) {
        if (o.podaci() == null || !o.podaci().containsKey("ip")) {
            return o;
        }
        Map<String, Object> podaci = new LinkedHashMap<>(o.podaci());
        podaci.remove("ip");
        return new ObavestenjeInfo(o.id(), o.vrsta(), o.studentId(), o.studentIme(), o.indeks(), podaci, o.kreirano(),
                o.procitano(), o.reseno(), o.godina());
    }

    private static <T> McpStrana<T> stranica(List<T> svi, Integer strana, int velicina) {
        int s = strana(strana);
        if (s < 1) {
            throw new SystemException(McpStrana.NEISPRAVNA_STRANA, HttpStatus.BAD_REQUEST);
        }
        int brojStrana = (svi.size() + velicina - 1) / velicina;
        long od = (long) (s - 1) * velicina;
        List<T> stavke = od >= svi.size() ? List.of() : svi.subList((int) od, (int) Math.min(svi.size(), od + velicina));
        return new McpStrana<>(stavke, s, brojStrana, svi.size());
    }

    private static int strana(Integer strana) {
        return strana == null ? 1 : strana;
    }

    private static LocalDate datum(String tekst, String ime) {
        if (tekst == null || tekst.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(tekst.strip());
        } catch (DateTimeParseException e) {
            throw new SystemException("Neispravan parametar: " + ime + " (datum, npr. 2026-12-08).", HttpStatus.BAD_REQUEST);
        }
    }

    private static Long obavezan(Long id, String ime) {
        if (id == null) {
            throw new SystemException("Neispravan parametar: " + ime + ".", HttpStatus.BAD_REQUEST);
        }
        return id;
    }
}
