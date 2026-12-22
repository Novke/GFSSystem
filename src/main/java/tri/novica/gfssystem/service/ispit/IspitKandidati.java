package tri.novica.gfssystem.service.ispit;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tri.novica.gfssystem.dto.ispit.KandidatIspita;
import tri.novica.gfssystem.entity.ispit.Ispit;

import java.util.List;

/**
 * Jedino mesto pravila „koji studenti su vezani za ispit”. Tri kruga, svaki širi od prethodnog:
 * <ol>
 *   <li><b>publika</b> ({@link #publika}): grupa ispita i starija generacija koja je bila na predavanju istog predmeta i grupe
 *       (aktivnost ili čekiranje, bez ograničenja školske godine); njima ide najava ispita sa prijavom;</li>
 *   <li><b>prijava</b> ({@link #smeDaSePrijavi}): publika i starija generacija sa oznakom „stariji”;</li>
 *   <li><b>ispit</b> ({@link #smeNaIspit}, {@link #zaSpisak}): grupa ispita i cela starija generacija, isto kao online test
 *       ({@code Utility.smeNaNastavuGrupe}); koga nastavnik sme da doda i čiji zahtev za ulaz vidi.</li>
 * </ol>
 */
@Component
@RequiredArgsConstructor
public class IspitKandidati {

    private static final String SLUSA = """
            (EXISTS (SELECT 1 FROM aktivnosti a JOIN predavanja pr ON pr.id = a.predavanje_id
                            WHERE a.student_id = s.id AND pr.grupa_id = :g AND pr.predmet_id = :p)
             OR EXISTS (SELECT 1 FROM cekiranja c JOIN predavanja pr ON pr.id = c.predavanje_id
                            WHERE c.student_id = s.id AND pr.grupa_id = :g AND pr.predmet_id = :p))""";
    private static final String STARIJA_GENERACIJA = "sg.godina_upisa < :godinaUpisa";
    private static final String PUBLIKA = "(s.grupa_id = :g OR (" + STARIJA_GENERACIJA + " AND " + SLUSA + "))";
    private static final String PRIJAVA = "(s.grupa_id = :g OR (" + STARIJA_GENERACIJA
            + " AND (s.stariji = TRUE OR " + SLUSA + ")))";
    private static final String ISPIT = "(s.grupa_id = :g OR " + STARIJA_GENERACIJA + ")";

    private final NamedParameterJdbcTemplate jdbc;

    /** Koga nastavnik sme da stavi na spisak, redom prezime, ime, id. */
    public List<KandidatIspita> zaSpisak(Ispit ispit) {
        return jdbc.query("""
                SELECT s.id, s.ime, s.prezime, s.indeks, s.godina FROM studenti s JOIN grupe sg ON sg.id = s.grupa_id
                WHERE """ + ISPIT + " ORDER BY s.prezime, s.ime, s.id", parametri(ispit),
                (rs, i) -> new KandidatIspita(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        (Integer) rs.getObject(5)));
    }

    /** Studenti grupe ispita (spisak ispita bez prijave pri najavi), redom prezime, ime, id. */
    public List<Long> grupa(Ispit ispit) {
        return jdbc.queryForList("SELECT s.id FROM studenti s WHERE s.grupa_id = :g ORDER BY s.prezime, s.ime, s.id",
                parametri(ispit), Long.class);
    }

    /** Kome ide najava ispita sa prijavom, i njegova promena i otkazivanje dok je prijava otvorena; redom prezime, ime, id. */
    public List<Long> publika(Ispit ispit) {
        return jdbc.queryForList("SELECT s.id FROM studenti s JOIN grupe sg ON sg.id = s.grupa_id WHERE " + PUBLIKA
                + " ORDER BY s.prezime, s.ime, s.id", parametri(ispit), Long.class);
    }

    /** Vidi li student ispit sa prijavom i sme li sam da se prijavi. */
    public boolean smeDaSePrijavi(Long studentId, Ispit ispit) {
        return vazi(PRIJAVA, studentId, ispit);
    }

    /** Sme li nastavnik da ga stavi na spisak; ko sme, a nije na spisku, pravi zahtev za ulaz. */
    public boolean smeNaIspit(Long studentId, Ispit ispit) {
        return vazi(ISPIT, studentId, ispit);
    }

    private boolean vazi(String uslov, Long studentId, Ispit ispit) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM studenti s JOIN grupe sg ON sg.id = s.grupa_id WHERE s.id = :s AND "
                + uslov, parametri(ispit).addValue("s", studentId), Integer.class);
        return n != null && n > 0;
    }

    private static MapSqlParameterSource parametri(Ispit ispit) {
        Integer godinaUpisa = ispit.getGrupa().getGodinaUpisa();
        return new MapSqlParameterSource("g", ispit.getGrupa().getId())
                .addValue("p", ispit.getPredmet().getId())
                .addValue("godinaUpisa", godinaUpisa == null ? -1 : godinaUpisa);
    }
}
