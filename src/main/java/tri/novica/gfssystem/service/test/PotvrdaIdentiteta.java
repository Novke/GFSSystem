package tri.novica.gfssystem.service.test;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tri.novica.gfssystem.entity.Test;
import tri.novica.gfssystem.entity.test.TestPrimerak;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Potvrda identiteta na online testu (spec 24.3 i 24.14 tačka 3). Primerak je potvrđen kad ga je nastavnik potvrdio na
 * ovom testu, ili kad je potvrđen primerak istog studenta na drugom online testu <b>istog dana sa istog računara</b>
 * (ista prijava računara: isti uređaj načina RACUNAR kao aktivni uređaj oba primerka). Nasleđena potvrda se računa kad
 * zatreba (ulaz, predaja, polaganje, rezultat, konzola), jer primerak drugog testa dobija uređaj tek pri ulasku, posle
 * potvrde na prvom. Povlačenje potvrde briše potvrdu na svim tako povezanim primercima.
 */
@Component
@RequiredArgsConstructor
public class PotvrdaIdentiteta {

    private final NamedParameterJdbcTemplate jdbc;

    /** Da li primerak sme u polaganje i rezultat: test ne traži potvrdu, ili je potvrđen (sam ili nasleđeno). */
    public boolean potvrdjen(Test test, TestPrimerak p) {
        return !test.isPotvrdaIdentiteta() || vreme(p) != null;
    }

    /** Trenutak potvrde primerka: sopstvena, inače najranija nasleđena; {@code null} = nije potvrđen. */
    public LocalDateTime vreme(TestPrimerak p) {
        if (p.getIdentitetPotvrdjen() != null) return p.getIdentitetPotvrdjen();
        if (p.getId() == null || p.getAktivniUredjajId() == null) return null;
        return nasledjeno(List.of(p.getId())).get(p.getId());
    }

    /** Trenutak potvrde po primerku (sopstvena ili nasleđena); primerci bez potvrde nisu u mapi. */
    public Map<Long, LocalDateTime> vremena(Collection<TestPrimerak> primerci) {
        Map<Long, LocalDateTime> r = new HashMap<>();
        List<Long> bez = new ArrayList<>();
        for (TestPrimerak p : primerci) {
            if (p.getIdentitetPotvrdjen() != null) r.put(p.getId(), p.getIdentitetPotvrdjen());
            else if (p.getAktivniUredjajId() != null) bez.add(p.getId());
        }
        if (!bez.isEmpty()) r.putAll(nasledjeno(bez));
        return r;
    }

    /**
     * Primerci povezani sa ovim (isti student, drugi online test istog dana, isti aktivni uređaj RACUNAR), bez njega samog;
     * test pa primerak, redom po id-ju testa: tim redom ih zaključavaju i ulaz studenta i potvrda nastavnika.
     */
    public SortedMap<Long, Long> povezani(Long primerakId) {
        SortedMap<Long, Long> r = new TreeMap<>();
        jdbc.query("""
                SELECT q.test_id, q.id FROM test_primerci p
                  JOIN testovi t ON t.id = p.test_id
                  JOIN studentski_uredjaji u ON u.id = p.aktivni_uredjaj_id AND u.nacin = 'RACUNAR'
                  JOIN test_primerci q ON q.student_id = p.student_id AND q.aktivni_uredjaj_id = p.aktivni_uredjaj_id
                                      AND q.id <> p.id
                  JOIN testovi tq ON tq.id = q.test_id AND tq.datum = t.datum AND tq.nacin = 'ONLINE'
                WHERE p.id = :id""", new MapSqlParameterSource("id", primerakId),
                rs -> {
                    r.put(rs.getLong(1), rs.getLong(2));
                });
        return r;
    }

    private Map<Long, LocalDateTime> nasledjeno(List<Long> ids) {
        Map<Long, LocalDateTime> r = new HashMap<>();
        jdbc.query("""
                SELECT p.id, MIN(q.identitet_potvrdjen) FROM test_primerci p
                  JOIN testovi t ON t.id = p.test_id
                  JOIN studentski_uredjaji u ON u.id = p.aktivni_uredjaj_id AND u.nacin = 'RACUNAR'
                  JOIN test_primerci q ON q.student_id = p.student_id AND q.aktivni_uredjaj_id = p.aktivni_uredjaj_id
                                      AND q.id <> p.id AND q.identitet_potvrdjen IS NOT NULL AND q.stanje <> 'PONISTEN'
                  JOIN testovi tq ON tq.id = q.test_id AND tq.datum = t.datum AND tq.nacin = 'ONLINE'
                WHERE p.id IN (:ids) GROUP BY p.id""", new MapSqlParameterSource("ids", ids), rs -> {
            Timestamp ts = rs.getTimestamp(2);
            if (ts != null) r.put(rs.getLong(1), ts.toLocalDateTime());
        });
        return r;
    }
}
