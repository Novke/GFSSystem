package tri.novica.gfssystem.dto.ispit;

import java.util.List;

/** Nastavnik dodaje studenta na spisak; {@code testIds} {@code null} = svi testovi ispita. */
public record DodajNaIspitCmd(Long studentId, List<Long> testIds) {
}
