package tri.novica.gfssystem.dto.fajltest;

import tri.novica.gfssystem.entity.fajltest.PecatStanje;
import java.time.LocalDateTime;

/** {@code pokusajTudjeg}: otpremao je tuđ fajl, ili je neko otpremao njegov. */
public record FajlStudentaKonzole(LocalDateTime preuzet, LocalDateTime otpremljeno, int brojOtpremanja, PecatStanje pecat,
                                  boolean pokusajTudjeg, boolean bezPecataDozvoljeno) {}
