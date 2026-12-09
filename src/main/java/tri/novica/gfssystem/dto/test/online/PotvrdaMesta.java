package tri.novica.gfssystem.dto.test.online;

/** Potvrda indeksa uz postavljanje mesta koja nije uspela (spec učionica 5.1 korak 10): mesto je upisano, {@code greska} kaže zašto potvrde nema. */
public record PotvrdaMesta(String greska) {
}
