package tri.novica.gfssystem.service.test;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.exception.LockAcquisitionException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tri.novica.gfssystem.dto.test.online.IdentitetCmd;
import tri.novica.gfssystem.dto.test.online.KonzolaTesta;
import tri.novica.gfssystem.dto.test.online.MestoCmd;
import tri.novica.gfssystem.dto.test.online.PostavljenoMesto;
import tri.novica.gfssystem.dto.test.online.PotvrdaMesta;
import tri.novica.gfssystem.entity.Test;
import tri.novica.gfssystem.entity.test.TestSmena;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.service.ucionica.Racunari;
import tri.novica.gfssystem.service.ucionica.Racunari.IshodUcenja;
import tri.novica.gfssystem.service.ucionica.Racunari.PolozajRacunara;
import tri.novica.gfssystem.service.ucionica.Racunari.UredjajKojiUci;

import java.sql.SQLException;
import java.sql.Types;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Supplier;

/**
 * Mesto studenta na online testu (spec učionica 5.1-5.3): nastavnik postavlja ili uklanja mesto, a postavljanje se prenosi na sve
 * online testove istog dana na kojima student ima primerak (mesto prati studenta, ne uređaj), po smeni: zamena u istoj učionici,
 * izbacivanje inače. Zatvorene smene, pregledani testovi i poništeni primerci se ne diraju, osim ciljnog testa (ispravka istorije
 * dok nije „Završi evidentiranje”).
 * <p>
 * Javne metode nemaju {@code @Transactional}: transakciju mesta otvaraju same ({@link TransactionTemplate}, READ COMMITTED,
 * {@code em.clear()} prvo), a paketne metode {@link OnlineTestService} ({@code zakljucaj}, {@code smena},
 * {@code konzola(Test, TestSmena)}) joj se pridružuju. {@code obradiIstek} se ne zove. Ključevi (Dodatak A, spec 5.2), svaka
 * grupa jednim upitom i rastuće po id-ju: T ({@code testovi}) → U ({@code ucionice}) → P ({@code test_primerci}) → M
 * ({@code mesta_na_testu}) → R ({@code racunari}); {@code test_smene} se samo čita. Postavljanje uči računar studenta koga je
 * nastavnik postavio (5.4, {@link Racunari#izaberi} i {@link Racunari#uci}); učionica računara se zaključava sa ostalim učionicama.
 * Potvrda indeksa ({@code potvrdi}) je postojeće {@link OnlineTestService#identitet} u svojoj transakciji, posle commit-a mesta:
 * njen neuspeh ne poništava mesto. Posle ulaska sesijom RACUNAR {@link #posleUlaza} smešta studenta na naučeno mesto računara
 * (5.5), samo na testu u koji je ušao, kao najbolji pokušaj.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RasporedMesta {

    public static final String MESTO_SE_MENJA = "Mesto se upravo menja; pokušaj ponovo.";
    public static final String INDEKS_SE_MENJA = "Indeks se upravo menja; pokušaj ponovo.";
    public static final String NEMA_UCIONICE = "Učionica ne postoji.";
    static final String OBAVEZNO = "Učionica, red i kolona su obavezni.";
    static final String NAPOMENA_PREDUGACKA = "Napomena je predugačka.";
    static final String PONISTEN = "Primerak je poništen.";
    static final String PREGLEDAN = "Evidentiranje je završeno.";
    static final String SISTEMSKA = "Sistemska greška.";
    static final int MAX_NAPOMENA = 200;

    /** Tačke na kojima test ubacuje svoj korak (druga nit, izuzetak); u radu je kuka prazna. */
    enum Korak {
        POSLE_PRIPREME, POSLE_TESTOVA, POSLE_UCIONICA, PRE_POTVRDE, RACUNAR_VIDJEN, SMESTANJE_POSLE_TESTA, SMESTANJE_PRE_RACUNARA
    }

    interface Kuka {
        void na(Korak k);
    }

    volatile Kuka kuka = k -> {};

    private final OnlineTestService online;
    private final Racunari racunari;
    private final NamedParameterJdbcTemplate jdbc;
    private final EntityManager em;
    private final PlatformTransactionManager transakcije;
    private final Clock clock;

    /** Student i datum ciljnog primerka, ciljni testovi (rastuće) i studentovi primerci na njima (rastuće). */
    record Priprema(long studentId, LocalDate datum, List<Long> testIds, List<Long> primerakIds) {
    }

    private record Primerak(long id, long testId, String stanje, long smenaId, Long aktivniUredjajId) {
    }

    private record Ucionica(long id, String naziv, int redovi, int kolone) {
    }

    private record Mesto(long primerakId, long smenaId, long ucionicaId, int red, int kolona) {
        boolean isto(Mesto o) {
            return ucionicaId == o.ucionicaId && red == o.red && kolona == o.kolona;
        }
    }

    /** Red {@code mesta_na_testu} sa {@code postavio} (automatsko smeštanje). */
    private record RedMesta(long primerakId, long ucionicaId, int red, int kolona, String postavio) {
        boolean na(PolozajRacunara s) {
            return ucionicaId == s.ucionicaId() && red == s.red() && kolona == s.kolona();
        }
    }

    // ================================================================ postavljanje (5.1)

    public PostavljenoMesto postavi(Long testId, Long primerakId, MestoCmd cmd) {
        if (cmd == null || cmd.ucionicaId() == null || cmd.red() == null || cmd.kolona() == null) throw bad(OBAVEZNO);
        String napomena = napomena(cmd.napomena());
        Priprema pre = pripremi(testId, primerakId);
        kuka.na(Korak.POSLE_PRIPREME);
        KonzolaTesta konzola = pisi(() -> {
            Map<Long, Boolean> pregledani = zakljucajTestove(pre, testId, primerakId);
            Test test = online.zakljucaj(testId);
            TestSmena smena = online.smena(test);
            if (Boolean.TRUE.equals(test.getPregledan())) throw conflict(PREGLEDAN);

            LocalDateTime sada = LocalDateTime.now(clock);
            Optional<UredjajKojiUci> uredjaj = racunari.izaberi(primerakId, pre.primerakIds(), sada);
            Set<Long> ucioniceZaKljuc = new TreeSet<>(trenutneUcionice(pre.primerakIds()));
            ucioniceZaKljuc.add(cmd.ucionicaId());
            uredjaj.map(UredjajKojiUci::ucionicaRacunara).ifPresent(ucioniceZaKljuc::add);
            Map<Long, Ucionica> ucionice = zakljucajUcionice(ucioniceZaKljuc);
            kuka.na(Korak.POSLE_UCIONICA);
            Ucionica cilj = ucionice.get(cmd.ucionicaId());
            if (cilj == null) throw new SystemException(NEMA_UCIONICE, HttpStatus.NOT_FOUND);
            int red = cmd.red();
            int kolona = cmd.kolona();
            if (red < 1 || red > cilj.redovi() || kolona < 1 || kolona > cilj.kolone()) {
                throw bad("Klupa %d · %d je van učionice „%s“ (%d × %d).".formatted(red, kolona, cilj.naziv(), cilj.redovi(), cilj.kolone()));
            }

            Map<Long, Primerak> primerci = zakljucajPrimerke(pre.primerakIds());
            Primerak ciljni = primerci.get(primerakId);
            if (ciljni == null) throw conflict(MESTO_SE_MENJA);
            if ("PONISTEN".equals(ciljni.stanje())) throw conflict(PONISTEN);

            Set<Long> zatvorene = zatvoreneSmene(primerci.values());
            for (Primerak p : primerci.values()) {
                boolean ostali = p.id() != ciljni.id();
                if (ostali && (zatvorene.contains(p.smenaId()) || Boolean.TRUE.equals(pregledani.get(p.testId()))
                        || "PONISTEN".equals(p.stanje()))) {
                    continue;
                }
                smesti(p, cilj.id(), red, kolona, sada);
            }
            uredjaj.ifPresent(u -> uci(u, cilj, red, kolona, ucionice.keySet(), sada));
            return online.konzola(test, smena);
        });
        if (!Boolean.TRUE.equals(cmd.potvrdi())) return new PostavljenoMesto(konzola, null);
        return potvrdi(testId, primerakId, napomena, konzola);
    }

    /**
     * Korak 7 za jednu smenu: X (primerak) ide na S; ko je na S (Y) prelazi na staro mesto X-a ako je ono u istoj učionici
     * (zadržava svoj {@code postavio} i {@code postavljeno}), inače ostaje bez mesta. Redosled naredbi ne krši
     * {@code uk_mesta_na_testu_mesto}: obriši X, pa pomeri ili obriši Y, pa upiši X.
     */
    private void smesti(Primerak x, long ucionicaId, int red, int kolona, LocalDateTime sada) {
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("sm", x.smenaId()).addValue("x", x.id())
                .addValue("u", ucionicaId).addValue("r", red).addValue("k", kolona);
        List<Mesto> redovi = jdbc.query("""
                SELECT primerak_id, smena_id, ucionica_id, red, kolona FROM mesta_na_testu
                WHERE smena_id = :sm AND (primerak_id = :x OR (ucionica_id = :u AND red = :r AND kolona = :k))
                FOR UPDATE""", p, (rs, i) -> new Mesto(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getInt(4), rs.getInt(5)));
        Mesto staro = redovi.stream().filter(m -> m.primerakId() == x.id()).findFirst().orElse(null);
        Mesto zauzeto = redovi.stream().filter(m -> m.primerakId() != x.id()).findFirst().orElse(null);
        if (staro != null) {
            jdbc.update("DELETE FROM mesta_na_testu WHERE primerak_id = :x", p);
        }
        if (zauzeto != null) {
            MapSqlParameterSource y = new MapSqlParameterSource("y", zauzeto.primerakId());
            if (staro != null && staro.ucionicaId() == ucionicaId) {
                jdbc.update("UPDATE mesta_na_testu SET red = :r, kolona = :k WHERE primerak_id = :y",
                        y.addValue("r", staro.red()).addValue("k", staro.kolona()));
            } else {
                jdbc.update("DELETE FROM mesta_na_testu WHERE primerak_id = :y", y);
            }
        }
        jdbc.update("""
                INSERT INTO mesta_na_testu (primerak_id, smena_id, ucionica_id, red, kolona, postavio, postavljeno)
                VALUES (:x, :sm, :u, :r, :k, :postavio, :sada)""",
                p.addValue("postavio", MestaTesta.NASTAVNIK).addValue("sada", sada));
    }

    /**
     * Korak 8, učenje računara (5.4), samo za studenta X (nikad za zamenjenog Y). Računar se posle izbora uređaja pomerio u učionicu
     * koju korak 5 nije zaključao: direktni put vraća 409 (transakcija mesta se poništava), zamenski ne uči ništa.
     */
    private void uci(UredjajKojiUci u, Ucionica cilj, int red, int kolona, Set<Long> zakljucane, LocalDateTime sada) {
        if (racunari.uci(u, cilj.id(), red, kolona, zakljucane, sada) == IshodUcenja.NEZAKLJUCANA && u.direktan()) {
            throw conflict(MESTO_SE_MENJA);
        }
    }

    /**
     * Korak 10, posle commit-a mesta: postojeće {@code identitet} sa svojim istekom, pravilima i nasleđivanjem (24.14). Neuspeh ne
     * poništava mesto: odgovor nosi konzolu iz transakcije mesta i poruku. Kuka {@code PRE_POTVRDE} je unutar {@code try}, pa se
     * njen izuzetak tretira kao izuzetak potvrde.
     */
    private PostavljenoMesto potvrdi(Long testId, Long primerakId, String napomena, KonzolaTesta konzola) {
        try {
            em.clear();
            kuka.na(Korak.PRE_POTVRDE);
            return new PostavljenoMesto(online.identitet(testId, primerakId, new IdentitetCmd(true, napomena)), null);
        } catch (SystemException e) {
            return new PostavljenoMesto(konzola, new PotvrdaMesta(e.getMessage()));
        } catch (RuntimeException e) {
            if (zastoj(e)) {
                log.info("Potvrda indeksa uz mesto: zastoj, primerak={}, {}", primerakId, e.getClass().getSimpleName());
                return new PostavljenoMesto(konzola, new PotvrdaMesta(INDEKS_SE_MENJA));
            }
            log.warn("Potvrda indeksa uz mesto nije uspela: primerak={}, {}", primerakId, e.getClass().getSimpleName());
            return new PostavljenoMesto(konzola, new PotvrdaMesta(SISTEMSKA));
        }
    }

    /** Zastoj (MySQL 1213) ili isteklo čekanje na ključ (1205), prevedeno ili ne, bilo gde u lancu uzroka. */
    static boolean zastoj(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof PessimisticLockingFailureException || t instanceof jakarta.persistence.PessimisticLockException
                    || t instanceof jakarta.persistence.LockTimeoutException || t instanceof LockAcquisitionException) {
                return true;
            }
            if (t instanceof SQLException s && (s.getErrorCode() == 1205 || s.getErrorCode() == 1213)) return true;
        }
        return false;
    }

    // ================================================================ uklanjanje

    /**
     * Koraci 1-4, 5 (samo učionice trenutnih mesta studenta) i 6 kao {@link #postavi}; briše mesto ciljnog primerka i studentova
     * mesta na ostalim ciljnim testovima samo gde je isto mesto i smena nije zatvorena. Bez mesta: konzola bez promene.
     */
    public KonzolaTesta ukloni(Long testId, Long primerakId) {
        Priprema pre = pripremi(testId, primerakId);
        kuka.na(Korak.POSLE_PRIPREME);
        return pisi(() -> {
            zakljucajTestove(pre, testId, primerakId);
            Test test = online.zakljucaj(testId);
            TestSmena smena = online.smena(test);
            if (Boolean.TRUE.equals(test.getPregledan())) throw conflict(PREGLEDAN);

            Set<Long> ucioniceZaKljuc = trenutneUcionice(pre.primerakIds());
            if (!ucioniceZaKljuc.isEmpty()) zakljucajUcionice(ucioniceZaKljuc);
            kuka.na(Korak.POSLE_UCIONICA);

            Map<Long, Primerak> primerci = zakljucajPrimerke(pre.primerakIds());
            Primerak ciljni = primerci.get(primerakId);
            if (ciljni == null) throw conflict(MESTO_SE_MENJA);
            if ("PONISTEN".equals(ciljni.stanje())) throw conflict(PONISTEN);

            Map<Long, Mesto> mesta = new HashMap<>();
            jdbc.query("""
                    SELECT primerak_id, smena_id, ucionica_id, red, kolona FROM mesta_na_testu
                    WHERE primerak_id IN (:p) ORDER BY primerak_id FOR UPDATE""", new MapSqlParameterSource("p", pre.primerakIds()),
                    rs -> {
                        mesta.put(rs.getLong(1), new Mesto(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getInt(4), rs.getInt(5)));
                    });
            Mesto staro = mesta.get(primerakId);
            if (staro != null) {
                Set<Long> zatvorene = zatvoreneSmene(primerci.values());
                List<Long> brisi = new ArrayList<>();
                brisi.add(primerakId);
                for (Primerak p : primerci.values()) {
                    Mesto m = mesta.get(p.id());
                    if (p.id() != ciljni.id() && m != null && m.isto(staro) && !zatvorene.contains(p.smenaId())) brisi.add(p.id());
                }
                jdbc.update("DELETE FROM mesta_na_testu WHERE primerak_id IN (:p)", new MapSqlParameterSource("p", brisi));
            }
            return online.konzola(test, smena);
        });
    }

    // ================================================================ automatsko smeštanje posle ulaska (5.5)

    /**
     * Posle uspešnog ulaska sesijom RACUNAR (5.5; zove ga {@code NalogTestoviRest.ulaz}, ulazak je već potvrđen). Tri transakcije
     * (READ COMMITTED, {@code em.clear()} prvo): (1) uređaj se veže za oznaku računara (D), (2) računar je viđen (R) i daje svoje
     * naučeno mesto S, (3) smeštanje samo na ovom testu, ključevi T (samo ovaj test) → U (učionica računara i sadašnjeg mesta) → P
     * (samo ovaj primerak) → M → R (poslednja naredba). Pravilo: student već na S, mesto koje je postavio nastavnik ili S zauzeto:
     * ništa; inače student prelazi na S sa {@code postavio = RACUNAR} (i preuzimanje na drugom računaru). Nikad ne izbacuje, ne
     * potvrđuje indeks i ne uči. Računar pomeren posle koraka 2: transakcija se poništava.
     * <p>
     * Najbolji pokušaj: grešku smeštanja (i zastoj) hvata i beleži sama, a koraci 1 i 2 ostaju upisani; izuzetak iz koraka 1 i 2 ide
     * pozivaocu, koji ga beleži i studentu vraća odgovor ulaza.
     */
    public void posleUlaza(Long studentId, Long uredjajId, Long testId, String oznakaHes) {
        if (studentId == null || uredjajId == null || testId == null || oznakaHes == null) return;
        pisi(() -> {
            racunari.vezi(uredjajId, oznakaHes);
            return null;
        });
        Optional<PolozajRacunara> polozaj = pisi(() -> {
            Optional<PolozajRacunara> s = racunari.osvezi(oznakaHes);
            kuka.na(Korak.RACUNAR_VIDJEN);
            return s;
        });
        if (polozaj.isEmpty()) return;
        Long primerakId = jdbc.query("SELECT id FROM test_primerci WHERE test_id = :t AND student_id = :s",
                new MapSqlParameterSource().addValue("t", testId).addValue("s", studentId),
                (rs, i) -> rs.getLong(1)).stream().findFirst().orElse(null);
        if (primerakId == null) return;
        try {
            smestiPosleUlaza(primerakId, uredjajId, testId, oznakaHes, polozaj.get());
        } catch (RuntimeException e) {
            log.warn("Smeštanje posle ulaza nije uspelo: primerak={}, {}", primerakId, e.getClass().getSimpleName());
        }
    }

    /**
     * Koraci 4-6 iz 5.5 u jednoj transakciji. Sadašnje mesto primerka se čita posle ključa T (kao u {@link #postavi}): posle njega
     * ga menja samo ko drži ključ učionice, pa učionica sadašnjeg mesta ulazi u ključ U.
     */
    private void smestiPosleUlaza(long primerakId, long uredjajId, Long testId, String oznakaHes, PolozajRacunara s) {
        TransactionTemplate tx = new TransactionTemplate(transakcije);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tx.executeWithoutResult(status -> {
            em.clear();
            Test test = online.zakljucaj(testId);
            kuka.na(Korak.SMESTANJE_POSLE_TESTA);
            if (Boolean.TRUE.equals(test.getPregledan())) return;

            Set<Long> ucioniceZaKljuc = new TreeSet<>(trenutneUcionice(List.of(primerakId)));
            ucioniceZaKljuc.add(s.ucionicaId());
            Ucionica ucionica = zakljucajUcionice(ucioniceZaKljuc).get(s.ucionicaId());
            if (ucionica == null || s.red() > ucionica.redovi() || s.kolona() > ucionica.kolone()) return;

            Primerak p = zakljucajPrimerke(List.of(primerakId)).get(primerakId);
            if (p == null || !Objects.equals(p.aktivniUredjajId(), uredjajId) || "PONISTEN".equals(p.stanje())
                    || !zatvoreneSmene(List.of(p)).isEmpty()) {
                return;
            }
            if (!sedniNaRacunar(p, s, LocalDateTime.now(clock))) return;

            kuka.na(Korak.SMESTANJE_PRE_RACUNARA);
            Optional<PolozajRacunara> sada = racunari.zaOznakuForUpdate(oznakaHes);
            if (sada.isEmpty() || !sada.get().istoMesto(s)) status.setRollbackOnly();
        });
    }

    /**
     * Korak 5 iz 5.5 na smeni primerka (redovi {@code mesta_na_testu} sa {@code FOR UPDATE}): student već na S, mesto koje je
     * postavio nastavnik (bilo gde) ili S zauzeo neko drugi: ništa ({@code false}). Inače se stari red (postavio računar) briše i
     * student upisuje na S sa {@code postavio = RACUNAR} i {@code postavljeno} = sada.
     */
    private boolean sedniNaRacunar(Primerak x, PolozajRacunara s, LocalDateTime sada) {
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("sm", x.smenaId()).addValue("x", x.id())
                .addValue("u", s.ucionicaId()).addValue("r", s.red()).addValue("k", s.kolona());
        List<RedMesta> redovi = jdbc.query("""
                SELECT primerak_id, ucionica_id, red, kolona, postavio FROM mesta_na_testu
                WHERE smena_id = :sm AND (primerak_id = :x OR (ucionica_id = :u AND red = :r AND kolona = :k))
                FOR UPDATE""", p,
                (rs, i) -> new RedMesta(rs.getLong(1), rs.getLong(2), rs.getInt(3), rs.getInt(4), rs.getString(5)));
        RedMesta staro = redovi.stream().filter(m -> m.primerakId() == x.id()).findFirst().orElse(null);
        if (staro != null && (staro.na(s) || MestaTesta.NASTAVNIK.equals(staro.postavio()))) return false;
        if (redovi.stream().anyMatch(m -> m.primerakId() != x.id())) return false;
        if (staro != null) jdbc.update("DELETE FROM mesta_na_testu WHERE primerak_id = :x", p);
        jdbc.update("""
                INSERT INTO mesta_na_testu (primerak_id, smena_id, ucionica_id, red, kolona, postavio, postavljeno)
                VALUES (:x, :sm, :u, :r, :k, :postavio, :sada)""",
                p.addValue("postavio", MestaTesta.RACUNAR).addValue("sada", sada));
        return true;
    }

    // ================================================================ pripremno čitanje i ključevi

    /** Korak 1: pripremno čitanje, bez transakcije i bez ključeva; nema primerka na ovom testu: 404. */
    private Priprema pripremi(Long testId, Long primerakId) {
        return procitaj(testId, primerakId)
                .orElseThrow(() -> new SystemException(OnlineTestService.NEMA_PRIMERKA, HttpStatus.NOT_FOUND));
    }

    /**
     * Ciljni testovi: online testovi istog dana ({@code testovi.datum} jednak, {@code nacin = 'ONLINE'}) na kojima student ima
     * primerak, bilo kog stanja; ciljni test je uvek u skupu (i bez datuma), pa test koji nije online stiže do {@code zakljucaj}.
     */
    private Optional<Priprema> procitaj(Long testId, Long primerakId) {
        if (testId == null || primerakId == null) return Optional.empty();
        MapSqlParameterSource p = new MapSqlParameterSource().addValue("p", primerakId).addValue("t", testId);
        List<Map<String, Object>> ciljni = jdbc.queryForList("""
                SELECT p.student_id, t.datum FROM test_primerci p JOIN testovi t ON t.id = p.test_id
                WHERE p.id = :p AND p.test_id = :t""", p);
        if (ciljni.isEmpty()) return Optional.empty();
        long studentId = ((Number) ciljni.getFirst().get("student_id")).longValue();
        Object d = ciljni.getFirst().get("datum");
        LocalDate datum = d instanceof java.sql.Date sd ? sd.toLocalDate() : (LocalDate) d;
        List<Long> testIds = new ArrayList<>();
        List<Long> primerakIds = new ArrayList<>();
        jdbc.query("""
                SELECT t.id, p.id FROM testovi t JOIN test_primerci p ON p.test_id = t.id
                WHERE p.student_id = :s AND (t.id = :t OR (t.datum = :d AND t.nacin = 'ONLINE'))
                ORDER BY t.id, p.id""",
                new MapSqlParameterSource().addValue("s", studentId).addValue("t", testId)
                        .addValue("d", datum == null ? null : java.sql.Date.valueOf(datum), Types.DATE),
                rs -> {
                    testIds.add(rs.getLong(1));
                    primerakIds.add(rs.getLong(2));
                });
        Collections.sort(primerakIds);
        return Optional.of(new Priprema(studentId, datum, List.copyOf(testIds), List.copyOf(primerakIds)));
    }

    /**
     * Koraci 2 i 3: ključ T na svim ciljnim testovima jednim upitom (rastuće), pa isto pripremno čitanje pod ključem; promenjen
     * skup testova, datum ili skup studentovih primeraka (i nestao ciljni primerak): 409. Vraća {@code pregledan} po testu.
     */
    private Map<Long, Boolean> zakljucajTestove(Priprema pre, Long testId, Long primerakId) {
        Map<Long, Boolean> pregledani = new HashMap<>();
        jdbc.query("SELECT id, pregledan FROM testovi WHERE id IN (:ids) ORDER BY id FOR UPDATE",
                new MapSqlParameterSource("ids", pre.testIds()),
                rs -> {
                    pregledani.put(rs.getLong(1), rs.getBoolean(2));
                });
        kuka.na(Korak.POSLE_TESTOVA);
        if (!procitaj(testId, primerakId).equals(Optional.of(pre))) throw conflict(MESTO_SE_MENJA);
        return pregledani;
    }

    /** Učionice u kojima student sada ima mesto na ciljnim testovima (čita se posle ključa T, bez ključa). */
    private Set<Long> trenutneUcionice(List<Long> primerakIds) {
        return new TreeSet<>(jdbc.queryForList("SELECT DISTINCT ucionica_id FROM mesta_na_testu WHERE primerak_id IN (:p)",
                new MapSqlParameterSource("p", primerakIds), Long.class));
    }

    /** Korak 5: ključ U jednim upitom, rastuće po id-ju; nepostojeće učionice nisu u mapi. */
    private Map<Long, Ucionica> zakljucajUcionice(Set<Long> ids) {
        Map<Long, Ucionica> r = new HashMap<>();
        jdbc.query("SELECT id, naziv, redovi, kolone FROM ucionice WHERE id IN (:ids) ORDER BY id FOR UPDATE",
                new MapSqlParameterSource("ids", ids),
                rs -> {
                    r.put(rs.getLong(1), new Ucionica(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getInt(4)));
                });
        return r;
    }

    /** Korak 6: ključ P na studentovim primercima ciljnih testova jednim upitom, rastuće (JDBC, ne {@code OnlineTestService.primerak}). */
    private Map<Long, Primerak> zakljucajPrimerke(List<Long> ids) {
        Map<Long, Primerak> r = new LinkedHashMap<>();
        jdbc.query("""
                SELECT id, test_id, stanje, aktivni_uredjaj_id, smena_id FROM test_primerci
                WHERE id IN (:ids) ORDER BY id FOR UPDATE""", new MapSqlParameterSource("ids", ids),
                rs -> {
                    r.put(rs.getLong(1), new Primerak(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getLong(5),
                            rs.getObject(4, Long.class)));
                });
        return r;
    }

    /** Smene primeraka koje su zatvorene ({@code test_smene} se samo čita, bez ključa). */
    private Set<Long> zatvoreneSmene(Collection<Primerak> primerci) {
        Set<Long> smene = new TreeSet<>();
        for (Primerak p : primerci) smene.add(p.smenaId());
        if (smene.isEmpty()) return Set.of();
        return new HashSet<>(jdbc.queryForList("SELECT id FROM test_smene WHERE id IN (:sm) AND zatvorena IS NOT NULL",
                new MapSqlParameterSource("sm", smene), Long.class));
    }

    // ================================================================ pomoćno

    private static String napomena(String napomena) {
        String n = napomena == null || napomena.isBlank() ? null : napomena.strip();
        if (n != null && n.length() > MAX_NAPOMENA) throw bad(NAPOMENA_PREDUGACKA);
        return n;
    }

    /** Transakcija mesta: READ COMMITTED, {@code em.clear()} prvo (open-in-view drži isti {@code EntityManager} kroz zahtev). */
    private <T> T pisi(Supplier<T> posao) {
        TransactionTemplate tx = new TransactionTemplate(transakcije);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return tx.execute(s -> {
            em.clear();
            return posao.get();
        });
    }

    private static SystemException bad(String poruka) {
        return new SystemException(poruka, HttpStatus.BAD_REQUEST);
    }

    private static SystemException conflict(String poruka) {
        return new SystemException(poruka, HttpStatus.CONFLICT);
    }
}
