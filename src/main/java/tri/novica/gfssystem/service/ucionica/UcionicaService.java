package tri.novica.gfssystem.service.ucionica;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tri.novica.gfssystem.dto.ucionica.RacunarInfo;
import tri.novica.gfssystem.dto.ucionica.UcionicaCmd;
import tri.novica.gfssystem.dto.ucionica.UcionicaInfo;
import tri.novica.gfssystem.entity.ucionica.Ucionica;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.ucionica.UcionicaRepository;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Učionice i njihovi računari (spec učionica 5.6 i 7.2): spisak, pravljenje, izmena (naziv i veličina), brisanje i „Zaboravi
 * računar”.
 * <p>
 * Javne metode nemaju {@code @Transactional}: svaka otvara svoju kratku transakciju kroz {@code TransactionTemplate} u READ COMMITTED,
 * a prva naredba u njoj je {@code em.clear()} (open-in-view drži jedan {@code EntityManager} kroz ceo zahtev, pa bi ključ vratio
 * entitet pročitan ranije). Ključevi po redosledu iz spec 5.2: pravljenje i brisanje uzimaju U svih učionica rastuće
 * ({@code findAllForUpdate}), izmena i „Zaboravi računar” U svoje učionice, pa tek onda M i R (brisanje van veličine, računar).
 * Provera „smena u toku” je čitanje bez ključa.
 * <p>
 * Smena je u toku kad ima otvoren ulaz u poslednjih 12 sati i nije zatvorena, za bilo koji online test (i bez obaveze računara);
 * zaboravljen test (ulaz otvoren pre više od 12 sati) ne blokira učionicu.
 */
@Service
@RequiredArgsConstructor
public class UcionicaService {

    public static final int MAX_UCIONICA = 20;
    public static final int MAX_NAZIV = 60;
    public static final int MAX_VELICINA = 10;

    public static final String NAZIV_OBAVEZAN = "Naziv učionice je obavezan.";
    public static final String NAZIV_PREDUGACAK = "Naziv je predugačak (najviše 60 znakova).";
    public static final String VELICINA = "Broj klupa i računara u redu je od 1 do 10.";
    public static final String NEMA_UCIONICE = "Učionica ne postoji.";
    public static final String NEMA_RACUNARA = "Računar ne postoji.";
    public static final String NAJVISE = "Najviše 20 učionica.";
    public static final String POSLEDNJA = "Mora da postoji bar jedna učionica.";
    public static final String SEDI_U_TOKU = "U ovoj učionici sedi student na testu koji je u toku.";

    /** Smena otvorena pre više od ovoga, a nikad zatvorena (zaboravljen test), nije u toku. */
    static final int SATI_U_TOKU = 12;

    private final UcionicaRepository ucionice;
    private final Racunari racunari;
    private final NamedParameterJdbcTemplate jdbc;
    private final EntityManager em;
    private final PlatformTransactionManager transakcije;
    private final Clock clock;

    /** Kuka za test: poziva se u transakciji izmene ili pravljenja odmah posle provere jedinstvenosti naziva. */
    volatile Runnable posleProvereNaziva = () -> {};

    /** Sve učionice po {@code id}; glavna je prva (najmanji id), uz broj računara sa naučenim mestom. */
    public List<UcionicaInfo> spisak() {
        return citaj(() -> {
            List<Ucionica> sve = ucionice.findAll(Sort.by("id"));
            Map<Long, Integer> broj = racunari.brojPoUcionici();
            Long glavna = sve.isEmpty() ? null : sve.getFirst().getId();
            return sve.stream().map(u -> info(u, u.getId().equals(glavna), broj.getOrDefault(u.getId(), 0))).toList();
        });
    }

    /** Nova učionica: najviše {@value #MAX_UCIONICA}, naziv jedinstven bez obzira na velika slova i dijakritike. */
    public UcionicaInfo napravi(UcionicaCmd cmd) {
        Podaci p = proveri(cmd);
        return uzNaziv(p.naziv(), () -> pisi(() -> {
            List<Ucionica> sve = ucionice.findAllForUpdate();
            if (sve.size() >= MAX_UCIONICA) {
                throw new SystemException(NAJVISE, HttpStatus.CONFLICT);
            }
            proveriNaziv(p.naziv(), null);
            posleProvereNaziva.run();
            Ucionica u = new Ucionica();
            u.setNaziv(p.naziv());
            u.setRedovi(p.redovi());
            u.setKolone(p.kolone());
            ucionice.saveAndFlush(u);
            boolean glavna = sve.stream().noneMatch(x -> x.getId() < u.getId());
            return info(u, glavna, 0);
        }));
    }

    /**
     * Cela zamena naziva i veličine. Preimenovanje i povećanje su uvek dozvoljeni; smanjenje se odbija kad van nove veličine sedi
     * student na smeni u toku, a inače briše ostala mesta i računare van nove veličine.
     */
    public UcionicaInfo izmeni(Long id, UcionicaCmd cmd) {
        Podaci p = proveri(cmd);
        return uzNaziv(p.naziv(), () -> pisi(() -> {
            Ucionica u = zakljucaj(id);
            proveriNaziv(p.naziv(), id);
            posleProvereNaziva.run();
            if (p.redovi() < u.getRedovi() || p.kolone() < u.getKolone()) {
                Optional<int[]> uToku = mestoUToku(id, p.redovi(), p.kolone());
                if (uToku.isPresent()) {
                    throw new SystemException("Van nove veličine sedi student na testu koji je u toku (Klupa " + uToku.get()[0]
                            + " · " + uToku.get()[1] + "). Prvo ga premesti.", HttpStatus.CONFLICT);
                }
                jdbc.update("DELETE FROM mesta_na_testu WHERE ucionica_id = :u AND (red > :r OR kolona > :k)", velicina(id, p));
                racunari.obrisiVan(id, p.redovi(), p.kolone());
            }
            u.setNaziv(p.naziv());
            u.setRedovi(p.redovi());
            u.setKolone(p.kolone());
            ucionice.saveAndFlush(u);
            Long glavna = jdbc.queryForObject("SELECT MIN(id) FROM ucionice", Map.of(), Long.class);
            return info(u, id.equals(glavna), racunari.brojPoUcionici().getOrDefault(id, 0));
        }));
    }

    /** Brisanje; kaskadom nestaju računari i mesta u učionici. Poslednja učionica i učionica sa studentom na smeni u toku: 409. */
    public void obrisi(Long id) {
        pisi(() -> {
            List<Ucionica> sve = ucionice.findAllForUpdate();
            Ucionica u = sve.stream().filter(x -> x.getId().equals(id)).findFirst().orElseThrow(UcionicaService::nemaUcionice);
            if (sve.size() == 1) {
                throw new SystemException(POSLEDNJA, HttpStatus.CONFLICT);
            }
            if (mestoUToku(id, null, null).isPresent()) {
                throw new SystemException(SEDI_U_TOKU, HttpStatus.CONFLICT);
            }
            ucionice.delete(u);
            ucionice.flush();
            return null;
        });
    }

    /** Računari učionice po (red, kolona). */
    public List<RacunarInfo> racunari(Long id) {
        return citaj(() -> {
            if (id == null || !ucionice.existsById(id)) {
                throw nemaUcionice();
            }
            return racunari.zaUcionicu(id);
        });
    }

    /** „Zaboravi računar”: računar mora biti u toj učionici (404 i kad je u drugoj). */
    public void zaboravi(Long id, Long racunarId) {
        pisi(() -> {
            zakljucaj(id);
            if (racunarId == null || !racunari.zaboravi(id, racunarId)) {
                throw new SystemException(NEMA_RACUNARA, HttpStatus.NOT_FOUND);
            }
            return null;
        });
    }

    // ---------------------------------------------------------------- pravila

    private record Podaci(String naziv, int redovi, int kolone) {
    }

    /** Provera tela pre transakcije: naziv (strip, 1-60 znakova), pa veličina 1-10 × 1-10. */
    private static Podaci proveri(UcionicaCmd cmd) {
        String naziv = cmd == null || cmd.naziv() == null ? "" : cmd.naziv().strip();
        if (naziv.isEmpty()) {
            throw new SystemException(NAZIV_OBAVEZAN, HttpStatus.BAD_REQUEST);
        }
        if (naziv.codePointCount(0, naziv.length()) > MAX_NAZIV) {
            throw new SystemException(NAZIV_PREDUGACAK, HttpStatus.BAD_REQUEST);
        }
        if (!uGranicama(cmd.redovi()) || !uGranicama(cmd.kolone())) {
            throw new SystemException(VELICINA, HttpStatus.BAD_REQUEST);
        }
        return new Podaci(naziv, cmd.redovi(), cmd.kolone());
    }

    private static boolean uGranicama(Integer n) {
        return n != null && n >= 1 && n <= MAX_VELICINA;
    }

    /** Naziv je jedinstven u kolaciji kolone ({@code utf8mb4_0900_ai_ci}: bez obzira na velika slova i dijakritike). */
    private void proveriNaziv(String naziv, Long id) {
        Integer isti = jdbc.queryForObject("SELECT COUNT(*) FROM ucionice WHERE naziv = :naziv AND id <> :id",
                new MapSqlParameterSource().addValue("naziv", naziv).addValue("id", id == null ? -1L : id), Integer.class);
        if (isti != null && isti > 0) {
            throw postoji(naziv);
        }
    }

    /**
     * Prvo mesto (po redu, pa koloni) u učionici na smeni u toku; sa veličinom samo mesta van nje. Čitanje bez ključa: mesta u
     * učionici menja samo ko drži njen ključ, a ovaj poziv ga drži.
     */
    private Optional<int[]> mestoUToku(long ucionicaId, Integer redovi, Integer kolone) {
        MapSqlParameterSource param = new MapSqlParameterSource()
                .addValue("u", ucionicaId)
                .addValue("od", LocalDateTime.now(clock).minusHours(SATI_U_TOKU))
                .addValue("r", redovi)
                .addValue("k", kolone);
        String sql = "SELECT m.red, m.kolona FROM mesta_na_testu m JOIN test_smene s ON s.id = m.smena_id"
                + " WHERE m.ucionica_id = :u" + (redovi == null ? "" : " AND (m.red > :r OR m.kolona > :k)")
                + " AND s.ulaz_otvoren IS NOT NULL AND s.zatvorena IS NULL AND s.ulaz_otvoren >= :od"
                + " ORDER BY m.red, m.kolona LIMIT 1";
        return jdbc.query(sql, param, (rs, i) -> new int[]{rs.getInt(1), rs.getInt(2)}).stream().findFirst();
    }

    private static MapSqlParameterSource velicina(long id, Podaci p) {
        return new MapSqlParameterSource().addValue("u", id).addValue("r", p.redovi()).addValue("k", p.kolone());
    }

    private Ucionica zakljucaj(Long id) {
        if (id == null) {
            throw nemaUcionice();
        }
        return ucionice.findByIdForUpdate(id).orElseThrow(UcionicaService::nemaUcionice);
    }

    /**
     * Kršenje {@code uk_ucionice_naziv} koje ipak stigne (dva preimenovanja istovremeno, svako pod ključem svoje učionice) je isti 409
     * kao provera naziva; ostala kršenja integriteta idu dalje.
     */
    private static UcionicaInfo uzNaziv(String naziv, Supplier<UcionicaInfo> posao) {
        try {
            return posao.get();
        } catch (DataIntegrityViolationException e) {
            if (krsiNaziv(e)) {
                throw postoji(naziv);
            }
            throw e;
        }
    }

    private static boolean krsiNaziv(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t.getMessage() != null && t.getMessage().contains("uk_ucionice_naziv")) {
                return true;
            }
        }
        return false;
    }

    private static SystemException postoji(String naziv) {
        return new SystemException("Učionica „" + naziv + "“ već postoji.", HttpStatus.CONFLICT);
    }

    private static SystemException nemaUcionice() {
        return new SystemException(NEMA_UCIONICE, HttpStatus.NOT_FOUND);
    }

    private static UcionicaInfo info(Ucionica u, boolean glavna, int racunara) {
        return new UcionicaInfo(u.getId(), u.getNaziv(), u.getRedovi(), u.getKolone(), glavna, racunara);
    }

    // ---------------------------------------------------------------- transakcije

    private <T> T citaj(Supplier<T> posao) {
        return transakcija(true).execute(s -> {
            em.clear();
            return posao.get();
        });
    }

    private <T> T pisi(Supplier<T> posao) {
        return transakcija(false).execute(s -> {
            em.clear();   // open-in-view: bez ovoga bi ključ vratio entitet pročitan ranije u istom zahtevu
            return posao.get();
        });
    }

    private TransactionTemplate transakcija(boolean samoCitanje) {
        TransactionTemplate tx = new TransactionTemplate(transakcije);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tx.setReadOnly(samoCitanje);
        return tx;
    }
}
