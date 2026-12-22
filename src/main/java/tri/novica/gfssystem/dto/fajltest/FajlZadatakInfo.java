package tri.novica.gfssystem.dto.fajltest;

/** Red u spisku zadataka sa fajlom. */
public record FajlZadatakInfo(Long id, Long predmetId, String naziv, int trajanjeMin, double maxPoena, int brojZahteva, boolean traziPdf,
                              boolean arhiviran, long brojTestova) {}
