package tri.novica.gfssystem.service.ispit;

import tri.novica.gfssystem.entity.push.VrstaStudentskogObavestenja;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/**
 * Sadržaj obaveštenja o ispitu jednom studentu (spec 4): naziv, predmet, datum, vreme i mesto njegove smene (posle objave),
 * napomena i testovi koje polaže (samo u mejlu). {@code vest} postoji samo uz {@code ISPIT_SMENA}.
 * Nikad grupa testa, tuđe ime ni poeni.
 */
public record PorukaIspita(VrstaStudentskogObavestenja vrsta, VestOSmeni vest, long ispitId, String naziv, String predmet,
                           LocalDate datum, LocalTime vreme, String mesto, String napomena, List<String> testovi) {

    /**
     * Šta je novo sa smenom: objavljen je raspored, studentu bez smene je dodeljena posle objave, ili je promenjena (premešten je
     * ili je smeni pomereno vreme ili mesto).
     */
    public enum VestOSmeni { OBJAVLJENA, ODREDJENA, PROMENJENA }

    private static final String[] DANI = {"ponedeljak", "utorak", "sreda", "četvrtak", "petak", "subota", "nedelja"};

    /** {@code ponedeljak 22. 12.} */
    public static String dan(LocalDate d) {
        return DANI[d.getDayOfWeek().getValue() - 1] + " " + d.getDayOfMonth() + ". " + d.getMonthValue() + ".";
    }

    /** {@code ponedeljak 22. 12. u 10:10, učionica 12}; bez datuma {@code datum uskoro}. */
    public String kad() {
        StringBuilder b = new StringBuilder(datum == null ? "datum uskoro" : dan(datum));
        if (vreme != null) b.append(" u ").append(IspitPravila.hhmm(vreme));
        if (mesto != null && !mesto.isBlank()) b.append(", ").append(mesto);
        return b.toString();
    }

    /** Naslov push-a i mejla po vrsti. */
    public String naslov() {
        return switch (vrsta) {
            case ISPIT_NAJAVA -> "Zakazan ispit: " + naziv;
            case ISPIT_PROMENA -> "Izmena ispita: " + naziv;
            case ISPIT_SMENA -> (vest == VestOSmeni.PROMENJENA ? "Promenjena smena: " : "Tvoja smena: ") + naziv;
            case ISPIT_OTKAZAN -> "Otkazan ispit: " + naziv;
            default -> naziv;
        };
    }
}
