package tri.novica.gfssystem.dto.test.online;

import tri.novica.gfssystem.dto.fajltest.FajlStudentaKonzole;
import java.time.LocalDateTime;
import tri.novica.gfssystem.entity.TestGrupa;

/**
 * Red konzole testa. {@code napoljuOdMs}: epoch ms poslednjeg NAPUSTIO bez VRATIO posle njega, dok je primerak U_TOKU; inače null.
 * {@code biraTest}: nije ušao u ovaj test, ali je prijavljen na računaru u učionici i nije ni u jednom testu (strana izbora).
 */
public record StudentKonzole(Long primerakId, Long studentId, String ime, String prezime, String indeks, TestGrupa grupaTesta, StanjePrimerkaKonzole stanje, int popunjeno, int ukupnoPolja, Long rokMs, int produzenjeMin, LocalDateTime predato, boolean racunar, int promenaUredjaja, int napustanja, int napustanjaSekundi, boolean drugaMreza, boolean prepisivao, Double poeni, LocalDateTime identitetPotvrdjen, Long napoljuOdMs, FajlStudentaKonzole fajl, boolean biraTest) {
}
