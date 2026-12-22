package tri.novica.gfssystem.dto.fajltest;

import java.util.List;

/** Kolona {@code test_primerak_zahtevi.nalaz}. {@code greska}: provera je pukla (vrsta izuzetka, bez sadržaja fajla). */
public record Nalaz(List<StavkaNalaza> stavke, String greska) {}
