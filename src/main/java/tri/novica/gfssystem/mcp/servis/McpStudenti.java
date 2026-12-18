package tri.novica.gfssystem.mcp.servis;

import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tri.novica.gfssystem.dto.beleska.BeleskaInfo;
import tri.novica.gfssystem.dto.beleska.SaveBeleskaCmd;
import tri.novica.gfssystem.dto.grupa.WaLinkCmd;
import tri.novica.gfssystem.dto.grupa.WaLinkInfo;
import tri.novica.gfssystem.dto.onboarding.OdbijPrijavuCmd;
import tri.novica.gfssystem.dto.prijava.DobrodoslicaInfo;
import tri.novica.gfssystem.dto.prijava.KodZaDiktiranjeInfo;
import tri.novica.gfssystem.dto.student.CreateStudentCmd;
import tri.novica.gfssystem.dto.student.StudentFilter;
import tri.novica.gfssystem.dto.student.StudentListItem;
import tri.novica.gfssystem.dto.student.UpdateStudentCmd;
import tri.novica.gfssystem.dto.student.pregled.StudentPregledDetails;
import tri.novica.gfssystem.dto.uzivo.OznakaPonasanjaInfo;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.service.BeleskaService;
import tri.novica.gfssystem.service.GrupaService;
import tri.novica.gfssystem.service.OcenjivanjeService;
import tri.novica.gfssystem.service.OnboardingService;
import tri.novica.gfssystem.service.PregledGrupeService;
import tri.novica.gfssystem.service.StudentService;
import tri.novica.gfssystem.service.prijava.StudentNalogServis;
import tri.novica.gfssystem.service.uzivo.OznakePonasanja;
import tri.novica.gfssystem.service.uzivo.RangTacnostiService;
import tri.novica.gfssystem.utility.Serija;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

/**
 * Fasada: studenti, grupe, upis preko QR-a i nalog studenta za Kloda (spec "MCP: sve što i nastavnik", 4.1). Zove iste
 * metode servisa kao nastavnički REST. <b>Lični podaci</b> (spec 2): svaki odgovor osim {@link #licno} prolazi kroz
 * {@link #bezLicnog}, koji iz JSON stabla na svakoj dubini briše {@code email}, {@code brojTelefona}, {@code datumRodjenja},
 * {@code opstina} i {@code token} (QR upisa). Kod za diktiranje, slanje koda, mejl dobrodošlice, opoziv uređaja i raskid Moodle
 * veze idu samo kroz {@link StudentNalogServis} (nikad kroz {@code KodServis} ni {@code DobrodosliceServis}).
 */
@Service
public class McpStudenti {

    static final int STUDENATA_PO_STRANI = 25;
    static final Sort SORT_STUDENATA = Sort.by("prezime", "ime", "id");

    /** Deo grupe studenata. */
    /** Ključevi koji ne izlaze ni iz jednog odgovora osim {@code student_licno} (spec 2). */
    static final List<String> LICNA_POLJA = List.of("email", "brojTelefona", "datumRodjenja", "opstina", "token");

    public enum DeoGrupe { STUDENTI, PREGLED, PRISUSTVO, UZIVO }

    /** Deo kartona studenta. */
    public enum DeoStudenta { PREGLED, PREDMETI, PREDMET, UZIVO, NALOG }

    /** Odluka o prijavi sa QR forme upisa. */
    public enum OdlukaUpisa { PRIHVATI, ODBIJ, PRIHVATI_SVE }

    /** Radnja nad nalogom studenta. */
    public enum RadnjaNaloga { POSALJI_KOD, POSALJI_DOBRODOSLICU, OPOZOVI_UREDJAJE, RASKINI_MOODLE }

    /** Kontakt podaci, beleške i oznake ponašanja jednog studenta: samo kad Novica traži baš to. */
    public record StudentLicno(Long id, String ime, String prezime, String indeks, int godina, String email,
                               String brojTelefona, LocalDate datumRodjenja, String opstina, List<BeleskaInfo> beleske,
                               List<OznakaPonasanjaInfo> oznakePonasanja) {
    }

    /**
     * Izmena studenta: {@code null} = bez promene; prazan tekst briše mejl, telefon, datum rođenja, opštinu ili
     * vokativ.
     */
    public record IzmenaStudenta(Long grupaId, String ime, String prezime, String indeks, Integer godina, String email,
                                 String brojTelefona, String datumRodjenja, String opstina, Boolean stariji,
                                 String vokativ) {
    }

    private final GrupaService grupe;
    private final StudentService studenti;
    private final PregledGrupeService pregledGrupe;
    private final RangTacnostiService rang;
    private final OcenjivanjeService ocenjivanje;
    private final StudentNalogServis nalozi;
    private final BeleskaService beleske;
    private final OznakePonasanja oznake;
    private final OnboardingService upisi;
    private final JsonMapper json;

    public McpStudenti(GrupaService grupe, StudentService studenti, PregledGrupeService pregledGrupe,
                       RangTacnostiService rang, OcenjivanjeService ocenjivanje, StudentNalogServis nalozi,
                       BeleskaService beleske, OznakePonasanja oznake, OnboardingService upisi, JsonMapper json) {
        this.grupe = grupe;
        this.studenti = studenti;
        this.pregledGrupe = pregledGrupe;
        this.rang = rang;
        this.ocenjivanje = ocenjivanje;
        this.nalozi = nalozi;
        this.beleske = beleske;
        this.oznake = oznake;
        this.upisi = upisi;
        this.json = json;
    }

    /** Grupe studenata, opciono samo jedne generacije (godina upisa). */
    public JsonNode grupe(Integer godina) {
        return bezLicnog(grupe.findAll().stream()
                .filter(g -> godina == null || godina.equals(g.getGodinaUpisa()))
                .toList());
    }

    /** Jedan deo grupe: spisak studenata, pregled po predmetu, matrica prisustva ili rang uživo. */
    public JsonNode grupa(Long grupaId, DeoGrupe deo, Long predmetId, Integer godina) {
        Long id = obavezan(grupaId, "grupaId");
        return bezLicnog(switch (deo == null ? DeoGrupe.STUDENTI : deo) {
            case STUDENTI -> grupe.findById(id);
            case PREGLED -> pregledGrupe.pregled(id, predmetId);
            case PRISUSTVO -> pregledGrupe.prisustvo(id, predmetId, godina);
            case UZIVO -> rang.zaGrupu(id, predmetId, godina);
        });
    }

    /** Pretraga studenata (ime, prezime ili indeks u {@code q}), po grupi; 25 po strani, po prezimenu. */
    public JsonNode pretraga(String q, Long grupaId, int strana) {
        McpStrana<StudentListItem> s = McpStrana.iz(studenti.pretraga(new StudentFilter(grupaId, null, q),
                McpStrana.zahtev(strana, STUDENATA_PO_STRANI, SORT_STUDENATA)));
        return bezLicnog(s);
    }

    /** Jedan deo kartona studenta. */
    public JsonNode student(Long studentId, DeoStudenta deo, Long predmetId, Integer godina) {
        Long id = obavezan(studentId, "studentId");
        return bezLicnog(switch (deo == null ? DeoStudenta.PREGLED : deo) {
            case PREGLED -> studenti.findById(id);
            case PREDMETI -> ocenjivanje.karticeStudenta(id);
            case PREDMET -> studenti.findByIdAndPredmet(id, obavezan(predmetId, "predmetId"));
            case UZIVO -> rang.zaStudenta(id, predmetId, godina);
            case NALOG -> nalozi.pregled(id);
        });
    }

    /** Kontakt podaci, beleške i oznake ponašanja (jedini put do njih). */
    public StudentLicno licno(Long studentId) {
        Long id = obavezan(studentId, "studentId");
        StudentPregledDetails s = studenti.findById(id);
        return new StudentLicno(s.getId(), s.getIme(), s.getPrezime(), s.getIndeks(), s.getGodina(), s.getEmail(),
                s.getBrojTelefona(), s.getDatumRodjenja(), s.getOpstina(), beleske.findByStudent(id), oznake.zaStudenta(id));
    }

    /**
     * Ručni unos studenta (indeks se čuva kanonski, duplikat po indeksu i godini je 400). Datum rođenja stiže kao tekst
     * {@code YYYY-MM-DD} (prazno ili {@code null} = bez datuma).
     */
    public JsonNode dodaj(CreateStudentCmd cmd, String datumRodjenja, String serija) {
        Serija.proveri(serija);
        if (cmd == null || cmd.getGrupaId() == null) {
            throw new SystemException("Neispravan parametar: grupaId.", HttpStatus.BAD_REQUEST);
        }
        cmd.setDatumRodjenja(datum(datumRodjenja, null));
        return bezLicnog(studenti.create(cmd));
    }

    /**
     * Delimična izmena: {@code null} ostavlja polje kakvo jeste, prazan tekst briše mejl, telefon, opštinu ili datum
     * rođenja. Ostalo se čita iz kartona i šalje celo, jer {@code StudentService.update} menja ceo red.
     */
    public JsonNode izmeni(Long studentId, IzmenaStudenta iz, String serija) {
        Serija.proveri(serija);
        Long id = obavezan(studentId, "studentId");
        StudentPregledDetails s = studenti.findById(id);
        UpdateStudentCmd cmd = new UpdateStudentCmd(
                iz.grupaId() != null ? iz.grupaId() : s.getGrupaId(),
                iz.ime() != null ? iz.ime() : s.getIme(),
                iz.prezime() != null ? iz.prezime() : s.getPrezime(),
                iz.indeks() != null ? iz.indeks() : s.getIndeks(),
                iz.godina() != null ? iz.godina() : Integer.valueOf(s.getGodina()),
                brisiv(iz.email(), s.getEmail()),
                brisiv(iz.brojTelefona(), s.getBrojTelefona()),
                datum(iz.datumRodjenja(), s.getDatumRodjenja()),
                brisiv(iz.opstina(), s.getOpstina()),
                iz.stariji(),
                iz.vokativ());   // null ostavlja vokativ, prazan tekst ga briše (StudentService.update)
        return bezLicnog(studenti.update(id, cmd));
    }

    /** Nova beleška ({@code id} null), izmena ({@code id} i tekst) ili brisanje ({@code id} i {@code obrisi}). */
    public Object beleska(Long studentId, Long id, String tekst, boolean obrisi, String serija) {
        Serija.proveri(serija);
        if (obrisi) {
            beleske.delete(obavezan(id, "id"));
            return Map.of("obrisana", id);
        }
        SaveBeleskaCmd cmd = new SaveBeleskaCmd(tekst);
        return id == null ? beleske.create(obavezan(studentId, "studentId"), cmd) : beleske.update(id, cmd);
    }

    /** WhatsApp link grupe ({@code null} ili prazno briše). */
    public WaLinkInfo waLink(Long grupaId, String link, String serija) {
        Serija.proveri(serija);
        return grupe.postaviWaLink(obavezan(grupaId, "grupaId"), new WaLinkCmd(link));
    }

    /** QR sesije upisa grupe, ili jedna sesija sa prijavama (bez kontakata). */
    public JsonNode upisi(Long grupaId, Long sesijaId) {
        return bezLicnog(sesijaId != null ? upisi.details(sesijaId) : upisi.sesijeGrupe(obavezan(grupaId, "grupaId")));
    }

    /** Prihvata ili odbija jednu prijavu, ili prihvata sve na čekanju. */
    public JsonNode odluci(Long sesijaId, OdlukaUpisa odluka, Long prijavaId, String napomena, String serija) {
        Serija.proveri(serija);
        Long s = obavezan(sesijaId, "sesijaId");
        if (odluka == null) {
            throw new SystemException("Neispravan parametar: odluka.", HttpStatus.BAD_REQUEST);
        }
        return bezLicnog(switch (odluka) {
            case PRIHVATI -> upisi.prihvati(s, obavezan(prijavaId, "prijavaId"));
            case ODBIJ -> upisi.odbij(s, obavezan(prijavaId, "prijavaId"), new OdbijPrijavuCmd(napomena));
            case PRIHVATI_SVE -> upisi.prihvatiSve(s);
        });
    }

    /** Kod za diktiranje: šest cifara, važi 10 minuta, bez mejla. */
    public KodZaDiktiranjeInfo kodZaDiktiranje(Long studentId, String serija) {
        Serija.proveri(serija);
        return nalozi.kodZaDiktiranje(obavezan(studentId, "studentId"));
    }

    /**
     * Slanje koda mejlom, mejl dobrodošlice (jednokratan link koji prijavi uređaj; odgovor nosi masku mejla i rok linka, nikad
     * link), opoziv svih uređaja ili raskid Moodle veze.
     */
    public Map<String, Object> nalog(Long studentId, RadnjaNaloga radnja, String serija) {
        Serija.proveri(serija);
        Long id = obavezan(studentId, "studentId");
        if (radnja == null) {
            throw new SystemException("Neispravan parametar: radnja.", HttpStatus.BAD_REQUEST);
        }
        return switch (radnja) {
            case POSALJI_KOD -> {
                nalozi.posaljiKod(id);
                yield Map.of("poslato", true);
            }
            case POSALJI_DOBRODOSLICU -> {
                DobrodoslicaInfo d = nalozi.posaljiDobrodoslicu(id);
                yield Map.of("poslato", true, "mejl", d.mejl(), "istice", d.istice());
            }
            case OPOZOVI_UREDJAJE -> Map.of("opozvano", nalozi.opozoviUredjaje(id));
            case RASKINI_MOODLE -> {
                nalozi.raskiniMoodle(id);
                yield Map.of("raskinuto", true);
            }
        };
    }

    // ---- lični podaci van odgovora (spec 2) ----

    /**
     * Fail-closed: odgovor kao JSON stablo bez ključeva iz {@link #LICNA_POLJA} na bilo kojoj dubini, pa ni DTO koji se
     * kasnije proširi ugnježdenim studentom ili sesijom upisa ne provuče kontakt ni token QR-a. Jedini izuzetak je
     * {@link #licno}.
     */
    JsonNode bezLicnog(Object dto) {
        JsonNode n = json.valueToTree(dto);
        skini(n);
        return n;
    }

    private static void skini(JsonNode n) {
        if (n instanceof ObjectNode o) {
            o.remove(LICNA_POLJA);
        }
        if (n != null && n.isContainer()) {
            for (JsonNode d : n.values()) {
                skini(d);
            }
        }
    }

    /** Prazan tekst briše polje, {@code null} ostavlja staro. */
    private static String brisiv(String novo, String staro) {
        if (novo == null) {
            return staro;
        }
        String t = novo.strip();
        return t.isEmpty() ? null : t;
    }

    private static LocalDate datum(String novo, LocalDate staro) {
        if (novo == null) {
            return staro;
        }
        String t = novo.strip();
        if (t.isEmpty()) {
            return null;
        }
        try {
            return LocalDate.parse(t);
        } catch (DateTimeParseException e) {
            throw new SystemException("Neispravan parametar: datumRodjenja (npr. 2005-03-14).", HttpStatus.BAD_REQUEST);
        }
    }

    private static Long obavezan(Long id, String ime) {
        if (id == null) {
            throw new SystemException("Neispravan parametar: " + ime + ".", HttpStatus.BAD_REQUEST);
        }
        return id;
    }
}
