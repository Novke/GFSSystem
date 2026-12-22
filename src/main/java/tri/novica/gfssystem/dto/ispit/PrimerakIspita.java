package tri.novica.gfssystem.dto.ispit;

import tri.novica.gfssystem.entity.test.StanjePrimerka;

/** Primerak studenta u napravljenom testu ispita. */
public record PrimerakIspita(Long testId, StanjePrimerka stanje) {
}
