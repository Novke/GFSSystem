package tri.novica.gfssystem.service.ucionica;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;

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
}
