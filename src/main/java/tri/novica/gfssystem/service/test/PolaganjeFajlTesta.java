package tri.novica.gfssystem.service.test;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tri.novica.gfssystem.dto.fajltest.FajlPolaganja;
import tri.novica.gfssystem.dto.fajltest.PodnesiZalbuCmd;
import tri.novica.gfssystem.dto.test.online.RezultatTestaStudenta;
import tri.novica.gfssystem.entity.Test;
import tri.novica.gfssystem.entity.fajltest.*;
import tri.novica.gfssystem.entity.test.TestPrimerak;
import tri.novica.gfssystem.exceptions.OdbijenoOtpremanje;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.fajltest.PredatiFajlRepository;
import tri.novica.gfssystem.repository.fajltest.PrimerakZahtevRepository;
import tri.novica.gfssystem.repository.fajltest.TestFajlDefinicijaRepository;
import tri.novica.gfssystem.repository.fajltest.TestZalbaRepository;
import tri.novica.gfssystem.repository.test.TestPrimerakRepository;
import tri.novica.gfssystem.service.fajltest.FajlDokument;
import tri.novica.gfssystem.service.fajltest.FajlTestPrikaz;
import tri.novica.gfssystem.service.fajltest.OtpremanjeFajla;
import tri.novica.gfssystem.service.fajltest.SkladisteFajlova;
import tri.novica.gfssystem.service.fajltest.docx.DocxDatum;
import tri.novica.gfssystem.service.fajltest.docx.DocxPecat;
import tri.novica.gfssystem.service.portal.KontekstStudenta;

import java.security.SecureRandom;
import java.text.Normalizer;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HexFormat;

/**
 * Test sa fajlom za studenta (spec 7): preuzimanje opečaćenog fajla, otpremanje, svoj predati fajl i žalba. Ulaz, stanje, predaja i
 * rezultat su zajednički sa online testom ({@link PolaganjeOnlineTesta}), kao i pravila uređaja i roka. Tuđe i nepostojeće je 404.
 */
@Service
@Transactional
@RequiredArgsConstructor
@Slf4j
public class PolaganjeFajlTesta {

    public static final String ROK_ZALBE = "Rok za žalbe je istekao.";
    public static final String ZALBA_POSTOJI = "Žalba na ovaj zahtev je već poslata.";
    private static final SecureRandom PECAT = new SecureRandom();

    private final PolaganjeOnlineTesta polaganje;
    private final TestPrimerakRepository primerakRepository;
    private final TestFajlDefinicijaRepository definicijaRepository;
    private final PredatiFajlRepository fajlRepository;
    private final PrimerakZahtevRepository zahtevRepository;
    private final TestZalbaRepository zalbaRepository;
    private final OtpremanjeFajla otpremanje;
    private final FajlTestPrikaz prikaz;
    private final SkladisteFajlova skladiste;
    private final Clock clock;

    /** Početni fajl sa datumom testa i pečatom primerka; svako preuzimanje daje isti fajl. */
    public FajlDokument pocetni(long studentId, Long uredjajId, Long testId) {
        PolaganjeOnlineTesta.Kontekst k = zakljucaj(studentId, testId);
        polaganje.proveriIzmenu(k, uredjajId);
        TestPrimerak p = k.primerak();
        if (p.getPecat() == null) {
            byte[] b = new byte[16];
            PECAT.nextBytes(b);
            p.setPecat(HexFormat.of().formatHex(b));
        }
        if (p.getFajlPreuzet() == null) p.setFajlPreuzet(LocalDateTime.now(clock));
        primerakRepository.save(p);
        TestFajlDefinicija d = definicijaRepository.findById(testId).orElseThrow();
        log.info("Test sa fajlom: preuzet početni fajl, test={}, primerak={}", testId, p.getId());
        return new FajlDokument(naziv(k.test().getTipTesta().getNaziv(), p.getStudent().getIndeks()),
                DocxPecat.upisi(DocxDatum.upisi(skladiste.ucitaj(d.getPocetniPutanja()), k.test().getDatum()), p.getPecat()));
    }

    @Transactional(noRollbackFor = OdbijenoOtpremanje.class)
    public FajlPolaganja otpremi(long studentId, Long uredjajId, Long testId, VrstaFajla vrsta, FajlDokument fajl, Long izmenjenMs) {
        PolaganjeOnlineTesta.Kontekst k = zakljucaj(studentId, testId);
        polaganje.proveriIzmenu(k, uredjajId);
        otpremanje.primiOdStudenta(k.primerak(), definicijaRepository.findById(testId).orElseThrow(), vrsta, fajl, izmenjenMs);
        return prikaz.polaganje(k.test(), k.primerak());
    }

    public FajlDokument predati(long studentId, Long testId, Long fajlId) {
        PolaganjeOnlineTesta.Kontekst k = zakljucaj(studentId, testId);
        if (!polaganje.predatFajlVidljiv(k.test(), k.primerak())) throw KontekstStudenta.nema();
        PredatiFajl f = fajlRepository.findById(fajlId).filter(x -> x.getPrimerakId().equals(k.primerak().getId()))
                .orElseThrow(KontekstStudenta::nema);
        return new FajlDokument(f.getNaziv(), skladiste.ucitaj(f.getPutanja()));
    }

    /** Jedna žalba po zahtevu, od predaje do „Završi evidentiranje”, samo na zahtev koji student vidi. */
    public RezultatTestaStudenta zalba(long studentId, Long testId, int rb, PodnesiZalbuCmd cmd) {
        PolaganjeOnlineTesta.Kontekst k = zakljucaj(studentId, testId);
        Test t = k.test();
        TestPrimerak p = k.primerak();
        if (!polaganje.zahteviVidljivi(t, p)) throw KontekstStudenta.nema();
        PrimerakZahtev z = zahtevRepository.findByPrimerakIdAndRb(p.getId(), rb).orElseThrow(KontekstStudenta::nema);
        String tekst = cmd == null || cmd.tekst() == null ? "" : cmd.tekst().strip();
        if (tekst.length() < 10 || tekst.length() > 1000) throw OnlineTestService.bad("Žalba ima od 10 do 1000 znakova.");
        if (Boolean.TRUE.equals(t.getPregledan())) throw new SystemException(ROK_ZALBE, HttpStatus.CONFLICT);
        if (zalbaRepository.findByPrimerakZahtevId(z.getId()).isPresent()) throw new SystemException(ZALBA_POSTOJI, HttpStatus.CONFLICT);
        TestZalba a = new TestZalba();
        a.setPrimerakZahtevId(z.getId());
        a.setTekst(tekst);
        a.setPodneta(LocalDateTime.now(clock));
        a.setStanje(StanjeZalbe.PODNETA);
        zalbaRepository.saveAndFlush(a);
        log.info("Žalba na zahtev: test={}, primerak={}, zahtev={}", testId, p.getId(), rb);
        return polaganje.rezultatFajla(t, p);
    }

    private PolaganjeOnlineTesta.Kontekst zakljucaj(long studentId, Long testId) {
        PolaganjeOnlineTesta.Kontekst k = polaganje.zakljucaj(studentId, testId);
        if (!k.test().isFajl()) throw KontekstStudenta.nema();
        return k;
    }

    /** {@code <tip testa>-<indeks>.docx}, samo ASCII: ime putuje kroz stari Windows i Word. */
    static String naziv(String tipTesta, String indeks) {
        String s = (tipTesta + "-" + indeks).replace("đ", "dj").replace("Đ", "Dj");
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").replaceAll("[^A-Za-z0-9._-]+", "-");
        return s + ".docx";
    }
}
