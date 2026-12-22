package tri.novica.gfssystem.entity.ispit;

/** Kako je student došao na spisak ispita ({@code ispit_studenti.izvor}). */
public enum IzvorNaIspitu {
    /** Najava ispita bez prijave: svi studenti grupe. */
    SPISAK,
    /** Student se sam prijavio (ispit sa prijavom). */
    PRIJAVA,
    /** Nastavnik ga je dodao (ručno ili „Pusti u ovu smenu” za studenta van spiska). */
    NASTAVNIK
}
