package tri.novica.gfssystem.entity.ucenje;

/**
 * Grubo određen uređaj studenta (varchar(12) u {@code dogadjaji_ucenja} i {@code posete_ucenja}; spec podataka o učenju 4.1):
 * telefon, računar, ili {@code UCIONICA} = sesija računara u učionici (način prijave {@code RACUNAR}). Sam User-Agent se ne čuva.
 */
public enum UredjajUcenja {
    TELEFON, RACUNAR, UCIONICA
}
