package tri.novica.gfssystem.dto.test.online;

import java.time.LocalDateTime;
import tri.novica.gfssystem.entity.TestGrupa;

/**
 * Red konzole testa. {@code napoljuOdMs}: epoch ms poslednjeg NAPUSTIO bez VRATIO posle njega, dok je primerak U_TOKU; inače null.
 * {@code mesto} (spec učionica 7.1): mesto primerka iz {@code mesta_na_testu}, {@code null} bez mesta. {@code nacinPredaje}:
 * {@code STUDENT} | {@code ISTEK} | {@code NASTAVNIK}, {@code null} dok primerak nije predat i posle „Vrati u rad“.
 */
public record StudentKonzole(Long primerakId, Long studentId, String ime, String prezime, String indeks, TestGrupa grupaTesta, StanjePrimerkaKonzole stanje, int popunjeno, int ukupnoPolja, Long rokMs, int produzenjeMin, LocalDateTime predato, boolean racunar, int promenaUredjaja, int napustanja, int napustanjaSekundi, boolean drugaMreza, boolean prepisivao, Double poeni, LocalDateTime identitetPotvrdjen, Long napoljuOdMs,
                             MestoInfo mesto, String nacinPredaje) {
}
