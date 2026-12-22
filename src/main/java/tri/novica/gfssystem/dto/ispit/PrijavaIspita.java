package tri.novica.gfssystem.dto.ispit;

import java.time.LocalDateTime;

/** Prijava na ispit sa naloga: da li je još otvorena i rok. */
public record PrijavaIspita(boolean otvorena, LocalDateTime rok) {
}
