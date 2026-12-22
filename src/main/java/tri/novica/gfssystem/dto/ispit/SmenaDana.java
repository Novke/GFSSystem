package tri.novica.gfssystem.dto.ispit;

import java.util.List;

/** Smena na ekranu „Dan ispita”: napravljeni testovi i da li je trenutna. */
public record SmenaDana(Long id, int rb, String pocetak, boolean trenutna, List<NapravljenTest> testovi) {
}
