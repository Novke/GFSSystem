package tri.novica.gfssystem.dto.ispit;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Pravljenje i izmena ispita ({@code POST|PUT /ispiti}). U {@code PUT}-u testovi i smene sa {@code id} čuvaju red, bez
 * {@code id} su novi, izostavljeni se brišu. {@code posaljiMejl} važi samo za {@code PUT} najavljenog ispita (promena datuma,
 * mesta ili smene šalje obaveštenje; {@code null} = da).
 */
public record SacuvajIspitCmd(Long predmetId, Long grupaId, String naziv, LocalDate datum, String mesto, String napomena,
                              Boolean prijava, LocalDateTime rokPrijave, List<TestIspitaCmd> testovi,
                              List<SmenaIspitaCmd> smene, Boolean posaljiMejl) {

    /** Test ispita u komandi. */
    public record TestIspitaCmd(Long id, Long tipTestaId, Long sablonId, Integer trajanjeMin) {}

    /** Smena u komandi: {@code pocetak} {@code "HH:mm"}. */
    public record SmenaIspitaCmd(Long id, String pocetak, Integer kapacitet, String mesto) {}
}
