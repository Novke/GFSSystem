package tri.novica.gfssystem.service.fajltest;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tri.novica.gfssystem.entity.fajltest.*;
import tri.novica.gfssystem.entity.test.TestDogadjaj;
import tri.novica.gfssystem.entity.test.TestPrimerak;
import tri.novica.gfssystem.exceptions.OdbijenoOtpremanje;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.fajltest.PredatiFajlRepository;
import tri.novica.gfssystem.repository.test.TestDogadjajRepository;
import tri.novica.gfssystem.repository.test.TestPrimerakRepository;
import tri.novica.gfssystem.service.fajltest.docx.DocxCitac;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Prijem fajla i provera pečata (spec 4.2). Pozivalac drži ključ primerka i transakciju. */
@Component
@RequiredArgsConstructor
@Slf4j
public class OtpremanjeFajla {

    public static final String TUDJI = "Ovo nije fajl koji si ti preuzeo. Otpremi svoj fajl.";
    public static final String BEZ_PECATA = "Ovo nije fajl preuzet sa ove strane. Otpremi fajl koji si preuzeo ovde.";
    public static final String PREVISE = "Previše otpremanja. Javi se nastavniku.";
    /** Granica protiv punjenja diska; pošten rad je nikad ne dostigne. */
    private static final int MAX_OTPREMANJA = 100;
    private static final int MAX_PECATA_U_KOLONI = 15;   // 15 x 33 znaka staje u varchar(500)

    static final String DOGADJAJ_TUDJI = "FAJL_TUDJI";
    static final String DOGADJAJ_BEZ_PECATA = "FAJL_BEZ_PECATA";
    private static final Pattern VLASNICI = Pattern.compile("^primerak ([\\d, ]+):");

    private final PredatiFajlRepository fajlRepository;
    private final TestPrimerakRepository primerakRepository;
    private final TestDogadjajRepository dogadjajRepository;
    private final SkladisteFajlova skladiste;
    private final Clock clock;

    private record Pecat(PecatStanje stanje, List<TestPrimerak> tudji) {
        boolean samoTudji() {
            return stanje == PecatStanje.BEZ_PECATA && !tudji.isEmpty();
        }
    }

    public PredatiFajl primiOdStudenta(TestPrimerak p, TestFajlDefinicija d, VrstaFajla vrsta, FajlDokument f, Long izmenjenMs) {
        if (vrsta == VrstaFajla.PDF && !d.isTraziPdf()) throw new SystemException("Ovaj test ne traži PDF.", HttpStatus.BAD_REQUEST);
        long pokusaja = fajlRepository.countByPrimerakId(p.getId()) + dogadjajRepository.findByPrimerakIdOrderByVremeAscIdAsc(p.getId()).stream()
                .filter(x -> DOGADJAJ_TUDJI.equals(x.getVrsta()) || DOGADJAJ_BEZ_PECATA.equals(x.getVrsta())).count();
        if (pokusaja >= MAX_OTPREMANJA) throw new SystemException(PREVISE, HttpStatus.CONFLICT);
        Pecat pecat = procitaj(p, vrsta, f);
        if (pecat != null && pecat.samoTudji()) {
            String vlasnici = pecat.tudji().stream().limit(5).map(x -> x.getId().toString()).collect(Collectors.joining(", "));
            odbij(p, DOGADJAJ_TUDJI, "primerak " + vlasnici + ": " + f.naziv());
            throw new OdbijenoOtpremanje(TUDJI);
        }
        if (pecat != null && pecat.stanje() == PecatStanje.BEZ_PECATA && d.getBezPecata() == BezPecata.ODBIJ && !p.isBezPecataDozvoljeno()) {
            odbij(p, DOGADJAJ_BEZ_PECATA, f.naziv());
            throw new OdbijenoOtpremanje(BEZ_PECATA);
        }
        return sacuvaj(p, vrsta, f, pecat, izmenjenMs, Otpremio.STUDENT);
    }

    /** Nastavnik umesto studenta: prima se svaki čitljiv {@code .docx}; samo tuđ pečat se beleži kao {@code MESANO}, sa vlasnikom. */
    public PredatiFajl primiOdNastavnika(TestPrimerak p, FajlDokument f) {
        Pecat pecat = procitaj(p, VrstaFajla.DOCX, f);
        if (pecat.samoTudji()) pecat = new Pecat(PecatStanje.MESANO, pecat.tudji());
        return sacuvaj(p, VrstaFajla.DOCX, f, pecat, null, Otpremio.NASTAVNIK);
    }

    /** Primerci čiji je fajl neko pokušao da preda, iz događaja {@link #DOGADJAJ_TUDJI}. */
    static List<Long> vlasnici(TestDogadjaj d) {
        if (!DOGADJAJ_TUDJI.equals(d.getVrsta()) || d.getDetalj() == null) return List.of();
        Matcher m = VLASNICI.matcher(d.getDetalj());
        return m.find() ? Arrays.stream(m.group(1).split(", ")).map(Long::valueOf).toList() : List.of();
    }

    private Pecat procitaj(TestPrimerak p, VrstaFajla vrsta, FajlDokument f) {
        if (vrsta == VrstaFajla.PDF) {
            if (f.sadrzaj().length > FajlDokument.MAX_VELICINA) throw new SystemException("Fajl je veći od 10 MB.", HttpStatus.CONTENT_TOO_LARGE);
            if (!f.jePdf()) throw new SystemException("Fajl nije PDF.", HttpStatus.BAD_REQUEST);
            return null;
        }
        Set<String> pecati = DocxCitac.procitaj(f.sadrzaj()).pecati();
        boolean svoj = p.getPecat() != null && pecati.contains(p.getPecat());
        List<TestPrimerak> tudji = pecati.isEmpty() ? List.of() : primerakRepository.saPecatima(pecati).stream()
                .filter(x -> !x.getId().equals(p.getId())).sorted(Comparator.comparing(TestPrimerak::getId)).toList();
        return new Pecat(!svoj ? PecatStanje.BEZ_PECATA : tudji.isEmpty() ? PecatStanje.SVOJ : PecatStanje.MESANO, tudji);
    }

    private PredatiFajl sacuvaj(TestPrimerak p, VrstaFajla vrsta, FajlDokument f, Pecat pecat, Long izmenjenMs, Otpremio otpremio) {
        String putanja = SkladisteFajlova.folderPrimerka(p.getTestId(), p.getId()) + "/" + UUID.randomUUID() + FajlDokument.ekstenzija(vrsta);
        skladiste.snimi(putanja, f.sadrzaj());
        PredatiFajl r = new PredatiFajl();
        r.setPrimerakId(p.getId());
        r.setVrsta(vrsta);
        r.setNaziv(f.naziv());
        r.setVelicina(f.sadrzaj().length);
        r.setSha256(f.sha256());
        r.setPutanja(putanja);
        r.setOtpremljen(LocalDateTime.now(clock));
        r.setIzmenjenKodStudenta(vreme(izmenjenMs));
        r.setOtpremio(otpremio);
        if (pecat != null) {
            r.setPecatStanje(pecat.stanje());
            r.setPecatTudji(pecat.tudji().isEmpty() ? null : pecat.tudji().stream().limit(MAX_PECATA_U_KOLONI)
                    .map(TestPrimerak::getPecat).collect(Collectors.joining(",")));
        }
        r = fajlRepository.saveAndFlush(r);
        log.info("Fajl testa primljen: primerak={}, fajl={}, vrsta={}, velicina={}, otpremio={}, pecat={}", p.getId(), r.getId(), vrsta,
                r.getVelicina(), otpremio, r.getPecatStanje());
        return r;
    }

    private void odbij(TestPrimerak p, String vrsta, String detalj) {
        TestDogadjaj d = new TestDogadjaj();
        d.setPrimerakId(p.getId());
        d.setVrsta(vrsta);
        d.setDetalj(detalj.length() > 200 ? detalj.substring(0, 200) : detalj);
        d.setVreme(LocalDateTime.now(clock));
        dogadjajRepository.save(d);
        log.info("Fajl testa odbijen: primerak={}, razlog={}", p.getId(), vrsta);
    }

    /** Sat računara studenta sme da bude pogrešan; besmisleno vreme se ne prikazuje. */
    private LocalDateTime vreme(Long ms) {
        return ms == null || ms <= 0 || ms > 4_102_444_800_000L ? null : LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), clock.getZone());
    }
}
