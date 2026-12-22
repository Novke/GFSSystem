package tri.novica.gfssystem.service.ispit;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tri.novica.gfssystem.dto.ispit.KandidatIspita;
import tri.novica.gfssystem.entity.ispit.Ispit;

import java.util.List;

/**
 * Jedino pravilo „ko sme na ispit” (dopuna ugovora 3): student grupe ispita, ili student starije generacije (grupa upisana pre
 * grupe ispita) sa oznakom „stariji” (pravilo kandidata online testa) ili sa aktivnošću ili čekiranjem na predavanju istog
 * predmeta i grupe (pravilo „Naredni časovi”, bez ograničenja školske godine). Važi za prijavu, kandidate, zahtev za ulaz i
 * obaveštenje o najavi ispita sa prijavom.
 */
@Component
@RequiredArgsConstructor
public class IspitKandidati {

    private static final String USLOV = """
            (s.grupa_id = :g
             OR (sg.godina_upisa < :godinaUpisa AND (
                    s.stariji = TRUE
                 OR EXISTS (SELECT 1 FROM aktivnosti a JOIN predavanja pr ON pr.id = a.predavanje_id
                            WHERE a.student_id = s.id AND pr.grupa_id = :g AND pr.predmet_id = :p)
                 OR EXISTS (SELECT 1 FROM cekiranja c JOIN predavanja pr ON pr.id = c.predavanje_id
                            WHERE c.student_id = s.id AND pr.grupa_id = :g AND pr.predmet_id = :p))))""";

    private final NamedParameterJdbcTemplate jdbc;

    /** Svi koji smeju na ispit, redom prezime, ime, id. */
    public List<KandidatIspita> svi(Ispit ispit) {
        return jdbc.query("""
                SELECT s.id, s.ime, s.prezime, s.indeks, s.godina FROM studenti s JOIN grupe sg ON sg.id = s.grupa_id
                WHERE """ + USLOV + " ORDER BY s.prezime, s.ime, s.id", parametri(ispit),
                (rs, i) -> new KandidatIspita(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        (Integer) rs.getObject(5)));
    }

    /** Studenti grupe ispita (spisak ispita bez prijave pri najavi), redom prezime, ime, id. */
    public List<Long> grupa(Ispit ispit) {
        return jdbc.queryForList("SELECT s.id FROM studenti s WHERE s.grupa_id = :g ORDER BY s.prezime, s.ime, s.id",
                parametri(ispit), Long.class);
    }

    public boolean sme(Long studentId, Ispit ispit) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM studenti s JOIN grupe sg ON sg.id = s.grupa_id
                WHERE s.id = :s AND """ + USLOV, parametri(ispit).addValue("s", studentId), Integer.class);
        return n != null && n > 0;
    }

    private static MapSqlParameterSource parametri(Ispit ispit) {
        Integer godinaUpisa = ispit.getGrupa().getGodinaUpisa();
        return new MapSqlParameterSource("g", ispit.getGrupa().getId())
                .addValue("p", ispit.getPredmet().getId())
                .addValue("godinaUpisa", godinaUpisa == null ? -1 : godinaUpisa);
    }
}
