package tri.novica.gfssystem.service.prijava;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tri.novica.gfssystem.dto.prijava.DobrodoslicaInfo;
import tri.novica.gfssystem.entity.Student;
import tri.novica.gfssystem.entity.prijava.PozivStudenta;
import tri.novica.gfssystem.entity.prijava.VrstaPokusaja;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.StudentRepository;
import tri.novica.gfssystem.repository.prijava.PozivStudentaRepository;
import tri.novica.gfssystem.service.mejl.MejlPoruke;
import tri.novica.gfssystem.service.mejl.MejlServis;
import tri.novica.gfssystem.service.portal.KontekstStudenta;
import tri.novica.gfssystem.service.uzivo.TokenHash;
import tri.novica.gfssystem.utility.IndeksUtil;
import tri.novica.gfssystem.utility.TokenGenerator;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Mejl dobrodošlice (spec {@code 2026-12-16-mejl-dobrodoslice-design.md} u GFS-deploy): nastavnik sa kartice studenta šalje
 * mejl sa jednokratnim linkom {@code <front>/student/dobrodoslica#<token>}; dugme na toj stranici troši token
 * ({@code POST /public/nalog/poziv}) i prijavljuje uređaj kao kod sa mejla ({@code NacinPrijave.KOD}, 365 dana).
 * <ul>
 *   <li><b>Token:</b> 32 znaka iz {@link TokenGenerator}, u bazi samo {@link TokenHash}; važi {@link #TRAJANJE}, jednom; nov
 *       poziv istog studenta poništava ranije aktivne.</li>
 *   <li><b>Limiti bez novih vrednosti u bazi</b> (starija slika mora da čita sve redove {@code pokusaji}): slanje deli kantu
 *       "Pošalji kod" sa kartice ({@code KOD_SA_KARTICE}, 20 na sat ukupno), pogrešni tokeni kantu pogrešnih kodova po IP-u
 *       ({@code KOD_GRESKA_IP}, 20 na sat).</li>
 *   <li><b>Trošenje</b> je jedna transakcija pod zaključanim redom poziva ({@code SELECT ... FOR UPDATE}, {@code READ
 *       COMMITTED}), pa dva klika u isto vreme prijavljuju najviše jednom; svaki neuspeh (nepoznat, pogrešnog oblika,
 *       istekao, iskorišćen, poništen) je isti 410 {@value #ISTEKAO}.</li>
 *   <li><b>Slanje</b> ide kao {@link KodServis#posaljiOdNastavnika}: 503 bez SMTP-a, 429 preko kante, pa pod zaključanim
 *       redom studenta 404/409, poništavanje, upis i mejl posle commit-a ({@code MejlPosleCommita}).</li>
 * </ul>
 * Log: samo id-jevi i IP; nikad token, link, mejl ni ime.
 */
@Service
@Slf4j
public class DobrodosliceServis {

    public static final String ISTEKAO = "Link je istekao ili je već iskorišćen.";
    static final String BEZ_SMTP = "Slanje mejla trenutno ne radi.";
    static final Duration TRAJANJE = Duration.ofDays(7);

    private final StudentRepository studenti;
    private final PozivStudentaRepository pozivi;
    private final PokusajiServis pokusaji;
    private final MejlServis mejl;
    private final MejlPoruke poruke;
    private final ApplicationEventPublisher dogadjaji;
    private final MaskaMejla maska;
    private final TokenGenerator tokenGenerator;
    private final KontekstStudenta kontekst;
    private final Clock clock;
    private final TransactionTemplate zakljucano;

    public DobrodosliceServis(StudentRepository studenti, PozivStudentaRepository pozivi, PokusajiServis pokusaji,
                              MejlServis mejl, MejlPoruke poruke, ApplicationEventPublisher dogadjaji, MaskaMejla maska,
                              TokenGenerator tokenGenerator, KontekstStudenta kontekst, PlatformTransactionManager transakcije,
                              Clock clock) {
        this.studenti = studenti;
        this.pozivi = pozivi;
        this.pokusaji = pokusaji;
        this.mejl = mejl;
        this.poruke = poruke;
        this.dogadjaji = dogadjaji;
        this.maska = maska;
        this.tokenGenerator = tokenGenerator;
        this.kontekst = kontekst;
        this.clock = clock;
        this.zakljucano = new TransactionTemplate(transakcije);
        this.zakljucano.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /**
     * Šalje mejl dobrodošlice: 503 bez SMTP-a, 429 kad je kanta kartice puna, 404 {@code Ne postoji.}, 409
     * {@code Student nema mejl.}. Vraća masku mejla i rok linka. Ne sme da se pozove u spoljnoj transakciji (mejl ide posle
     * commit-a ove).
     */
    public DobrodoslicaInfo posalji(Long studentId) {
        if (!mejl.dostupan()) {
            throw new SystemException(BEZ_SMTP, 503);
        }
        if (pokusaji.dostignut(VrstaPokusaja.KOD_SA_KARTICE, KodServis.UKUPNO, KodServis.LIMIT_SA_KARTICE, KodServis.SAT)) {
            log.info("Dobrodošlica odbijena (limit sa kartice ukupno), student={}", studentId);
            throw new SystemException(KodServis.PREVISE, 429);
        }
        Slanje s = zakljucano.execute(tx -> posaljiZakljucano(studentId));
        log.info("Dobrodošlica poslata, student={}, ponistenihPoziva={}", studentId, s.ponisteno());
        return s.info();
    }

    private record Slanje(DobrodoslicaInfo info, int ponisteno) {}

    private Slanje posaljiZakljucano(Long studentId) {
        Student s = studenti.findByIdForUpdate(studentId).orElseThrow(() -> new SystemException("Ne postoji.", 404));
        if (s.getEmail() == null || s.getEmail().isBlank()) {
            throw new SystemException("Student nema mejl.", 409);
        }
        pokusaji.zabeleziUTransakciji(VrstaPokusaja.KOD_SA_KARTICE, KodServis.UKUPNO);
        LocalDateTime sada = LocalDateTime.now(clock);
        int ponisteno = pozivi.ponistiAktivne(s.getId(), sada);

        String token = tokenGenerator.novi();
        PozivStudenta p = new PozivStudenta();
        p.setStudentId(s.getId());
        p.setTokenHes(TokenHash.od(token));
        p.setKreiran(sada);
        p.setIstice(sada.plus(TRAJANJE));
        pozivi.save(p);

        String indeks = IndeksUtil.kanonski(s.getIndeks(), s.getGodina());
        List<String> predmeti = kontekst.predmeti(kontekst.kontekst(s.getId())).stream()
                .map(KontekstStudenta.Predmet::naziv).toList();
        String adresa = s.getEmail().trim();
        dogadjaji.publishEvent(poruke.dobrodoslica(adresa, s.vokativIliIme(), poruke.linkDobrodoslice(token),
                p.getIstice().toLocalDate(), IndeksUtil.jeJavniOblik(indeks) ? indeks : null, s.getGodina(), predmeti));
        return new Slanje(new DobrodoslicaInfo(maska.maska(adresa), p.getIstice()), ponisteno);
    }

    /**
     * Troši token iz linka i vraća id studenta. 429 posle {@value KodServis#LIMIT_GRESAKA_IP} pogrešnih na sat po IP-u (pre
     * provere tokena); svaki neuspeh je 410 {@value #ISTEKAO} i broji se po IP-u.
     */
    public Long iskoristi(String token, String ip) {
        if (pokusaji.dostignut(VrstaPokusaja.KOD_GRESKA_IP, ip, KodServis.LIMIT_GRESAKA_IP, KodServis.SAT)) {
            log.info("Poziv odbijen (limit po IP-u), ip={}", ip);
            throw new SystemException(KodServis.PREVISE, 429);
        }
        Long studentId = token != null && TokenGenerator.FORMAT.matcher(token).matches()
                ? zakljucano.execute(tx -> iskoristiZakljucano(TokenHash.od(token)))
                : null;
        if (studentId == null) {
            pokusaji.zabelezi(VrstaPokusaja.KOD_GRESKA_IP, ip);
            log.info("Poziv nije važeći, ip={}", ip);
            throw new SystemException(ISTEKAO, 410);
        }
        log.info("Poziv iskorišćen, student={}, ip={}", studentId, ip);
        return studentId;
    }

    private Long iskoristiZakljucano(String tokenHes) {
        Optional<PozivStudenta> red = pozivi.findByTokenHesForUpdate(tokenHes);
        if (red.isEmpty()) {
            return null;
        }
        PozivStudenta p = red.get();
        LocalDateTime sada = LocalDateTime.now(clock);
        if (p.getIskoriscen() != null || p.getPonisten() != null || !p.getIstice().isAfter(sada)) {
            return null;
        }
        p.setIskoriscen(sada);
        pozivi.save(p);
        return p.getStudentId();
    }
}
