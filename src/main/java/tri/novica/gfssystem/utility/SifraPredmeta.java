package tri.novica.gfssystem.utility;

import org.springframework.http.HttpStatus;
import tri.novica.gfssystem.exceptions.SystemException;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Šifra predmeta ({@code predmeti.sifra}, V35; spec {@code 2026-12-07-sifra-predmeta-student-design.md}, odeljak 3.1): u
 * adresi studentskog dela stoji umesto broja predmeta ({@code /student/uupr/ispiti}). Kanonski oblik je trimovan i velikim
 * slovima; 2-6 znakova A-Z i 0-9 (bez dijakritika, da adresa ostane čitljiva), bar jedno slovo (da se ne meša sa brojem
 * predmeta u starim adresama). Rezervisane su reči koje su ili mogu postati segmenti studentskog dela. Isti spisak i regex
 * ima front ({@code shared/util/sifra-predmeta.ts}).
 */
public final class SifraPredmeta {

    public static final String OBAVEZNA = "Šifra je obavezna.";
    public static final String NEISPRAVNA = "Šifra ima 2 do 6 znakova: slova A-Z i cifre, bar jedno slovo.";

    private static final Pattern OBLIK = Pattern.compile("^(?=.*[A-Z])[A-Z0-9]{2,6}$");

    /** Segmenti studentskog dela kraći od 7 znakova i reči koje to mogu postati. */
    public static final Set<String> REZERVISANE =
            Set.of("CAS", "JA", "MOODLE", "NALOG", "UPIS", "UZIVO", "POMOC", "ODJAVA", "TEST");

    private SifraPredmeta() {
    }

    /**
     * Kanonska šifra: {@code null} ili prazno posle trimovanja je 400 {@value #OBAVEZNA}, pogrešan oblik 400
     * {@value #NEISPRAVNA}, rezervisana reč 400 {@code Šifra X je rezervisana.}
     */
    public static String proveri(String sifra) {
        if (sifra == null || sifra.isBlank()) {
            throw new SystemException(OBAVEZNA, HttpStatus.BAD_REQUEST);
        }
        String s = sifra.strip().toUpperCase(Locale.ROOT);
        if (!OBLIK.matcher(s).matches()) {
            throw new SystemException(NEISPRAVNA, HttpStatus.BAD_REQUEST);
        }
        if (REZERVISANE.contains(s)) {
            throw new SystemException("Šifra " + s + " je rezervisana.", HttpStatus.BAD_REQUEST);
        }
        return s;
    }

    public static String zauzeta(String sifra) {
        return "Šifra " + sifra + " je zauzeta.";
    }
}
