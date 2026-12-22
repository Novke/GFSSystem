package tri.novica.gfssystem.dto.ispit;

import java.util.List;

/** Rezultat „Pripremi testove”: broj napravljenih testova, preskočeni parovi i upozorenja (tekst), ispit posle pripreme. */
public record PripremaTestova(int napravljeno, List<String> preskoceno, IspitDetails ispit) {
}
