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
import java.util.Optional;
import java.util.Set;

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
     * Uređaj koji uči mesto (5.4): RACUNAR sesija sa oznakom računara. {@code direktan} = aktivni uređaj ciljnog primerka (sme da
     * izbaci), inače zamenski (nikad ne izbacuje). {@code ucionicaRacunara} = učionica u kojoj je računar sa tom oznakom sada
     * naučen ili {@code null}; pozivalac je zaključava u koraku 5 iz 5.1.
     */
    public record UredjajKojiUci(long uredjajId, String oznakaHes, String opis, boolean direktan, Long ucionicaRacunara) {
    }

    /** Ishod učenja: naučio (upis ili pomeranje), preskočio (zamenski put ne izbacuje) ili računar u nezaključanoj učionici. */
    public enum IshodUcenja { NAUCIO, PRESKOCIO, NEZAKLJUCANA }

    private record Red(long id, long ucionicaId, int red, int kolona, boolean ovaj) {
    }

    /** Naučeno mesto računara (automatsko smeštanje, 5.5); bez oznake i heša. */
    public record PolozajRacunara(long id, long ucionicaId, int red, int kolona) {
        /** Isto mesto (učionica, red, kolona), bez obzira na id reda. */
        public boolean istoMesto(PolozajRacunara o) {
            return ucionicaId == o.ucionicaId && red == o.red && kolona == o.kolona;
        }
    }

    /**
     * Korak 1 smeštanja posle ulaska (5.5): RACUNAR uređaj (sesija) se veže za računar sa ovom oznakom (D x na jednom redu,
     * idempotentno). Kolonu piše samo JDBC; entitet {@code StudentskiUredjaj} je ne mapira.
     */
    public void vezi(long uredjajId, String oznakaHes) {
        jdbc.update("UPDATE studentski_uredjaji SET oznaka_racunara_hes = :hes WHERE id = :id", new MapSqlParameterSource()
                .addValue("hes", oznakaHes)
                .addValue("id", uredjajId));
    }

    /**
     * Korak 2 (5.5): računar je viđen ({@link #vidjen}, R x na jednom redu), pa njegovo naučeno mesto; prazno kad oznaka nema
     * naučeno mesto (nijedan red se ne pravi).
     */
    public Optional<PolozajRacunara> osvezi(String oznakaHes) {
        vidjen(oznakaHes);
        return jdbc.query("SELECT id, ucionica_id, red, kolona FROM racunari WHERE oznaka_hes = :hes",
                new MapSqlParameterSource("hes", oznakaHes), Racunari::polozaj).stream().findFirst();
    }

    /**
     * Korak 6 (5.5), poslednja naredba smeštanja: ključ R na računaru sa ovom oznakom i njegovo mesto sada (zaključano čitanje
     * vidi poslednje potvrđeno stanje); prazno kad ga je nastavnik u međuvremenu zaboravio.
     */
    public Optional<PolozajRacunara> zaOznakuForUpdate(String oznakaHes) {
        return jdbc.query("SELECT id, ucionica_id, red, kolona FROM racunari WHERE oznaka_hes = :hes FOR UPDATE",
                new MapSqlParameterSource("hes", oznakaHes), Racunari::polozaj).stream().findFirst();
    }

    private static PolozajRacunara polozaj(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new PolozajRacunara(rs.getLong(1), rs.getLong(2), rs.getInt(3), rs.getInt(4));
    }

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

    /**
     * Izbor uređaja koji uči (5.4), samo čitanje, posle ključa T i pre ključa U. Direktni put: aktivni uređaj ciljnog primerka, ako
     * je {@code RACUNAR} sa oznakom. Inače zamenski: od studentovih primeraka na ciljnim testovima onaj koji je poslednji ušao
     * ({@code usao} opadajuće, isto vreme: manji id), među onima čija smena nije zatvorena i čiji je ulaz otvoren u poslednjih 12
     * sati; njegov aktivni uređaj uči samo ako je {@code RACUNAR} sa oznakom, nije opozvan i važi. Ništa od toga: prazno.
     */
    public Optional<UredjajKojiUci> izaberi(long ciljniPrimerakId, List<Long> studentoviPrimerci, LocalDateTime sada) {
        Optional<UredjajKojiUci> direktan = jdbc.query("""
                SELECT u.id, u.oznaka_racunara_hes, u.opis
                FROM test_primerci p JOIN studentski_uredjaji u ON u.id = p.aktivni_uredjaj_id
                WHERE p.id = :p AND u.nacin = 'RACUNAR' AND u.oznaka_racunara_hes IS NOT NULL""",
                new MapSqlParameterSource("p", ciljniPrimerakId),
                (rs, i) -> new UredjajKojiUci(rs.getLong(1), rs.getString(2), rs.getString(3), true, null)).stream().findFirst();
        if (direktan.isPresent()) return direktan.map(this::saUcionicom);
        if (studentoviPrimerci.isEmpty()) return Optional.empty();
        List<UredjajKojiUci> zamenski = jdbc.query("""
                SELECT u.id, u.oznaka_racunara_hes, u.opis
                FROM test_primerci p
                JOIN test_smene s ON s.id = p.smena_id
                LEFT JOIN studentski_uredjaji u ON u.id = p.aktivni_uredjaj_id AND u.nacin = 'RACUNAR'
                    AND u.oznaka_racunara_hes IS NOT NULL AND u.opozvan IS NULL AND u.istice > :sada
                WHERE p.id IN (:ids) AND p.usao IS NOT NULL AND s.zatvorena IS NULL AND s.ulaz_otvoren >= :od
                ORDER BY p.usao DESC, p.id
                LIMIT 1""",
                new MapSqlParameterSource().addValue("ids", studentoviPrimerci).addValue("sada", sada)
                        .addValue("od", sada.minusHours(12)),
                (rs, i) -> {
                    long id = rs.getLong(1);
                    return rs.wasNull() ? null : new UredjajKojiUci(id, rs.getString(2), rs.getString(3), false, null);
                });
        return zamenski.isEmpty() || zamenski.getFirst() == null ? Optional.empty() : Optional.of(saUcionicom(zamenski.getFirst()));
    }

    private UredjajKojiUci saUcionicom(UredjajKojiUci u) {
        Long ucionica = jdbc.query("SELECT ucionica_id FROM racunari WHERE oznaka_hes = :hes",
                new MapSqlParameterSource("hes", u.oznakaHes()), (rs, i) -> rs.getLong(1)).stream().findFirst().orElse(null);
        return new UredjajKojiUci(u.uredjajId(), u.oznakaHes(), u.opis(), u.direktan(), ucionica);
    }

    /**
     * Učenje (5.4), posle ključa M. Zaključa jednim upitom, rastuće po id-ju, računar na mestu S i računar sa oznakom uređaja. Ako
     * je ijedan od njih u učionici van {@code zakljucaneUcionice}: {@code NEZAKLJUCANA}, ništa se ne menja. Direktni put obriše drugi
     * računar na S i upiše ili pomeri ovaj na S ({@code naucio} = {@code poslednji_put} = sada, {@code opis} iz uređaja). Zamenski upiše
     * samo računar bez mesta na mesto bez računara, inače {@code PRESKOCIO}.
     */
    public IshodUcenja uci(UredjajKojiUci u, long ucionicaId, int red, int kolona, Set<Long> zakljucaneUcionice, LocalDateTime sada) {
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("hes", u.oznakaHes()).addValue("u", ucionicaId).addValue("r", red).addValue("k", kolona)
                .addValue("opis", u.opis()).addValue("sada", sada);
        List<Red> redovi = jdbc.query("""
                SELECT id, ucionica_id, red, kolona, oznaka_hes = :hes FROM racunari
                WHERE oznaka_hes = :hes OR (ucionica_id = :u AND red = :r AND kolona = :k)
                ORDER BY id FOR UPDATE""", p,
                (rs, i) -> new Red(rs.getLong(1), rs.getLong(2), rs.getInt(3), rs.getInt(4), rs.getBoolean(5)));
        if (redovi.stream().anyMatch(r -> !zakljucaneUcionice.contains(r.ucionicaId()))) return IshodUcenja.NEZAKLJUCANA;
        Red ovaj = redovi.stream().filter(Red::ovaj).findFirst().orElse(null);
        if (!u.direktan()) {
            if (!redovi.isEmpty()) return IshodUcenja.PRESKOCIO;
            upisi(p);
            return IshodUcenja.NAUCIO;
        }
        for (Red r : redovi) {
            if (!r.ovaj()) jdbc.update("DELETE FROM racunari WHERE id = :id", new MapSqlParameterSource("id", r.id()));
        }
        if (ovaj == null) {
            upisi(p);
        } else {
            jdbc.update("""
                    UPDATE racunari SET ucionica_id = :u, red = :r, kolona = :k, opis = :opis, naucio = :sada, poslednji_put = :sada
                    WHERE id = :id""", p.addValue("id", ovaj.id()));
        }
        return IshodUcenja.NAUCIO;
    }

    private void upisi(MapSqlParameterSource p) {
        jdbc.update("""
                INSERT INTO racunari (oznaka_hes, ucionica_id, red, kolona, opis, naucio, poslednji_put)
                VALUES (:hes, :u, :r, :k, :opis, :sada, :sada)""", p);
    }
}
