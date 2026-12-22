package tri.novica.gfssystem.dto.fajltest;

import java.util.List;

/** Definicija zadatka kako se uvozi ({@code .json}, dodatak A specifikacije). */
public record DefinicijaZadatka(String naziv, Integer trajanjeMin, boolean traziPdf, String uputstvo, Sidra sidra, List<Zahtev> zahtevi) {}
