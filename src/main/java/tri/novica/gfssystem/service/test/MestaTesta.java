package tri.novica.gfssystem.service.test;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tri.novica.gfssystem.dto.test.online.MestoInfo;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * Mesta primeraka na online testu (spec učionica 4. i 7.1), samo čitanje: tabela {@code mesta_na_testu} (jedan red po primerku,
 * jedinstveno mesto po smeni) se piše i čita samo kroz JDBC, bez entiteta. Piše je {@code RasporedMesta}; ova klasa je odvojena da
 * {@link OnlineTestService} (konzola) i {@code RasporedMesta} ne zavise jedan od drugog u krug. Oznaka računara ni njen heš ne izlaze.
 */
@Component
@RequiredArgsConstructor
public class MestaTesta {

    /** Mesto je postavio nastavnik (kolona {@code mesta_na_testu.postavio}, {@link MestoInfo#postavio()}). */
    public static final String NASTAVNIK = "NASTAVNIK";
    /** Mesto je postavio računar koji pamti svoje mesto (automatsko smeštanje posle ulaska). */
    public static final String RACUNAR = "RACUNAR";

    private final NamedParameterJdbcTemplate jdbc;

    /** Mesto po id-u primerka, jednim upitom (spoj sa {@code ucionice} zbog naziva); primerci bez mesta nisu u mapi, prazna kolekcija ne pita bazu. */
    public Map<Long, MestoInfo> zaPrimerke(Collection<Long> primerakIds) {
        if (primerakIds == null || primerakIds.isEmpty()) return Map.of();
        Map<Long, MestoInfo> r = new HashMap<>();
        jdbc.query("""
                SELECT m.primerak_id, m.ucionica_id, u.naziv, m.red, m.kolona, m.postavio, m.postavljeno
                FROM mesta_na_testu m JOIN ucionice u ON u.id = m.ucionica_id
                WHERE m.primerak_id IN (:ids)""", new MapSqlParameterSource("ids", primerakIds),
                rs -> {
                    r.put(rs.getLong(1), new MestoInfo(rs.getLong(2), rs.getString(3), rs.getInt(4), rs.getInt(5),
                            rs.getString(6), rs.getTimestamp(7).toLocalDateTime()));
                });
        return r;
    }
}
