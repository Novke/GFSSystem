package tri.novica.gfssystem.dto.test.online;

/**
 * Drugi online test istog dana koji student još nije predao (spec 24.14 tačka 2): ekran „Predato“ ne odjavljuje računar,
 * nego čeka da nastavnik otvori ulaz ({@code ulazOtvoren}) i sam prelazi na njega.
 */
public record SledeciTest(Long testId, String naziv, boolean ulazOtvoren) {
}
