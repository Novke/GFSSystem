package tri.novica.gfssystem.dto.ispit;

/** Ekran „Tvoja smena je u …” na računaru: {@code mojaSmena} posle objave rasporeda, {@code trenutnaSmena} smena koja sada radi. */
public record UlazIspita(Long ispitId, String naziv, String mesto, String mojaSmena, String trenutnaSmena, StanjeUlaza stanje) {
}
