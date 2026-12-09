package tri.novica.gfssystem.service.ucionica;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tri.novica.gfssystem.dto.ucionica.RacunarInfo;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Računari u učionicama (spec učionica 4. i 5.4), samo JDBC: tabela {@code racunari} nema entitet. Računar je pregledač sa
 * oznakom {@code gfs_uredjaj} (u bazi samo njen SHA-256, {@code oznaka_hes}) i postoji samo dok ima naučeno mesto. Metode nemaju
 * svoju transakciju: zovu se u transakciji pozivaoca, po redosledu ključeva iz spec 5.2 (R je poslednji). Oznaka ni heš se ne loguju.
 */
@Component
@RequiredArgsConstructor
public class Racunari {

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    /**
     * Računar sa ovom oznakom je viđen: {@code poslednji_put} = sada (R x na jednom redu). Bez računara (oznaka nema naučeno mesto)
     * ne radi ništa; anonimni zahtev nikad ne pravi red. Poslednja naredba u transakciji pozivaoca.
     */
    public void vidjen(String oznakaHes) {
        jdbc.update("UPDATE racunari SET poslednji_put = :sada WHERE oznaka_hes = :hes", new MapSqlParameterSource()
                .addValue("sada", LocalDateTime.now(clock))
                .addValue("hes", oznakaHes));
    }

    /** Računari učionice po (red, kolona), za Podešavanja → Učionice; oznaka ni heš ne izlaze (spec 7.2). */
    public List<RacunarInfo> zaUcionicu(long ucionicaId) {
        return jdbc.query("""
                SELECT id, red, kolona, opis, naucio, poslednji_put FROM racunari
                WHERE ucionica_id = :u ORDER BY red, kolona""", new MapSqlParameterSource("u", ucionicaId),
                (rs, i) -> new RacunarInfo(rs.getLong("id"), rs.getInt("red"), rs.getInt("kolona"), rs.getString("opis"),
                        rs.getTimestamp("naucio").toLocalDateTime(), rs.getTimestamp("poslednji_put").toLocalDateTime()));
    }

    /** Broj računara sa naučenim mestom po id-u učionice (jedan upit); učionica bez računara nije u mapi. */
    public Map<Long, Integer> brojPoUcionici() {
        Map<Long, Integer> r = new HashMap<>();
        jdbc.query("SELECT ucionica_id, COUNT(*) FROM racunari GROUP BY ucionica_id", Map.of(),
                rs -> {
                    r.put(rs.getLong(1), rs.getInt(2));
                });
        return r;
    }

    /**
     * „Zaboravi računar” (R x jednog reda): briše računar samo ako je u toj učionici. {@code false} kad ga nema ili je u drugoj
     * učionici (pozivalac drži ključ te učionice, spec 5.2).
     */
    public boolean zaboravi(long ucionicaId, long racunarId) {
        return jdbc.update("DELETE FROM racunari WHERE id = :id AND ucionica_id = :u", new MapSqlParameterSource()
                .addValue("id", racunarId)
                .addValue("u", ucionicaId)) > 0;
    }

    /** Briše računare van nove veličine učionice (smanjenje, spec 5.6); pozivalac drži ključ učionice. Vraća broj obrisanih. */
    public int obrisiVan(long ucionicaId, int redovi, int kolone) {
        return jdbc.update("DELETE FROM racunari WHERE ucionica_id = :u AND (red > :r OR kolona > :k)", new MapSqlParameterSource()
                .addValue("u", ucionicaId)
                .addValue("r", redovi)
                .addValue("k", kolone));
    }
}
