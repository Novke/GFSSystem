package tri.novica.gfssystem.dto.ispit;

/**
 * Stanje ispita, računa se ({@code IspitPravila.stanje}), nikad se ne čuva: otkazan, pa održan (datum prošao ili su svi
 * napravljeni testovi završeni), pa testovi pripremljeni, raspored objavljen, najavljen, nacrt.
 */
public enum StanjeIspita {
    NACRT, NAJAVLJEN, RASPORED_OBJAVLJEN, TESTOVI_PRIPREMLJENI, ODRZAN, OTKAZAN
}
