package tri.novica.gfssystem.dto.ispit;

import java.time.LocalDate;
import java.util.List;

/** Ekran „Dan ispita”: smene sa testovima i otvoreni zahtevi za ulaz ovog ispita. */
public record DanIspita(Long ispitId, String naziv, LocalDate datum, List<SmenaDana> smene, List<ZahtevUlaza> zahtevi) {
}
