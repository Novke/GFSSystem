package tri.novica.gfssystem.entity.ispit;

/**
 * Stanje zahteva za ulaz van svoje smene ({@code ispit_zahtevi.stanje}). {@code ZATVOREN} = student više nema šta da čeka
 * (prešao u tekuću smenu, već radio test, sišao sa spiska) ili je ispit otkazan; niko ga nije odbio, pa nema ni pauze.
 */
public enum StanjeZahteva {
    CEKA, PUSTEN, ODBIJEN, ZATVOREN
}
