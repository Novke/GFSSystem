package tri.novica.gfssystem.dto.ispit;

import java.util.List;

/** Prijava studenta na ispit: testovi ispita koje polaže (bar jedan). */
public record PrijavaNaIspitCmd(List<Long> testIds) {
}
