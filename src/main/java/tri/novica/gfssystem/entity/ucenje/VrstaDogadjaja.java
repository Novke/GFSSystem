package tri.novica.gfssystem.entity.ucenje;

/**
 * Vrsta događaja u dnevniku učenja ({@code dogadjaji_ucenja.vrsta}, varchar(30); spec podataka o učenju 4.1). Server sam
 * upisuje sve osim poslednje tri, koje javlja pregledač preko {@code POST /public/nalog/dogadjaj}. Objekat
 * ({@code objekat_id}) je naveden uz svaku vrstu; nove vrste idu samo na kraj.
 */
public enum VrstaDogadjaja {
    /** Prijavljen student radi u nalogu (najviše jednom u 10 min po uređaju); bez objekta. */
    NALOG,
    /** Otvorena strana predmeta; objekat = predmet. */
    PREDMET,
    /** Otvoren pregled prezentacije (sa časa ili priprema za ispit); objekat = prezentacija. */
    PREZENTACIJA,
    /** Otvoreni "moji zadaci sa časa"; objekat = predmet. */
    MOJI_ZADACI,
    /** Otvorena ocena / predlog ocene; objekat = predmet. */
    OCENA,
    /** Namerno otvoren sopstveni rezultat testa ({@code ?pregled=1}); objekat = test. */
    REZULTAT_TESTA,
    /** Preuzet fajl iz naloga; objekat = fajl prezentacije. */
    FAJL,
    /** Fajl poslat sebi mejlom; objekat = fajl prezentacije. */
    FAJL_MEJL,
    /** Fajl preuzet sa {@code /f/<kod>} dok je u pregledaču prijavljen student; objekat = fajl prezentacije. */
    FAJL_KOD,
    /** Otvoren HTML materijal ({@code /prikaz}); objekat = fajl prezentacije. */
    HTML,
    /** Student uključio obaveštenja na uređaju; bez objekta. */
    PUSH_UKLJUCEN,
    /** Student isključio obaveštenja na uređaju; bez objekta. */
    PUSH_ISKLJUCEN,
    /** Pregledač javio instalaciju aplikacije ({@code appinstalled}); javlja front. */
    APLIKACIJA_INSTALIRANA,
    /** Nalog otvoren iz instalirane aplikacije, najviše jednom dnevno po uređaju; javlja front. */
    APLIKACIJA,
    /** Student dodirnuo push obaveštenje, {@code detalj} = vrsta obaveštenja; javlja service worker. */
    OBAVESTENJE_DODIR
}
