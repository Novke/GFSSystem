package tri.novica.gfssystem.dto.ispit;

import java.util.List;

/** Spisak ispita sa smenama; {@code obavesteno}/{@code neposlato} kao u {@link IspitDetails}. */
public record SpisakIspita(Long ispitId, boolean rasporedObjavljen, List<IspitSmenaInfo> smene, List<IspitStudentInfo> studenti,
                           Integer obavesteno, Integer neposlato) {
}
