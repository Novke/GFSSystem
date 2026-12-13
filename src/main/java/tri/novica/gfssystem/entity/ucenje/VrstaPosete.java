package tri.novica.gfssystem.entity.ucenje;

/**
 * Strana čiju posetu meri pregledač ({@code posete_ucenja.vrsta}, varchar(20); spec podataka o učenju 4.2) i šta je
 * {@code objekat_id}: prezentacija, fajl (HTML materijal), tip vežbanja (grupa zadataka) ili test.
 */
public enum VrstaPosete {
    PREZENTACIJA, HTML, VEZBANJE, REZULTAT_TESTA
}
