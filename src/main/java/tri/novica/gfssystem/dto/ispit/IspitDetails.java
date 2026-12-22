package tri.novica.gfssystem.dto.ispit;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Ispit za nastavnika. {@code obavesteno}/{@code neposlato} su brojevi mejlova (stavljenih u red / nestavljenih) iz radnje koja je
 * slala mejl; {@code null} kad mejl nije slat. {@code upozorenja} = šta nastavnik treba da zna (test bez šablona, smene dele zadatke).
 */
public record IspitDetails(Long id, Oznaka predmet, Oznaka grupa, String naziv, LocalDate datum, String mesto, StanjeIspita stanje,
                           boolean prijava, LocalDateTime rokPrijave, long brojStudenata, String napomena,
                           LocalDateTime najavljen, LocalDateTime rasporedObjavljen, LocalDateTime otkazan,
                           List<IspitTestInfo> testovi, List<IspitSmenaInfo> smene, List<NapravljenTest> napravljeniTestovi,
                           List<String> upozorenja, Integer obavesteno, Integer neposlato) {

    public IspitDetails saObavestenjem(Integer obavesteno, Integer neposlato) {
        return new IspitDetails(id, predmet, grupa, naziv, datum, mesto, stanje, prijava, rokPrijave, brojStudenata, napomena,
                najavljen, rasporedObjavljen, otkazan, testovi, smene, napravljeniTestovi, upozorenja, obavesteno, neposlato);
    }
}
