package tri.novica.gfssystem.service.ucenje;

import jakarta.servlet.http.HttpServletRequest;
import tri.novica.gfssystem.entity.ucenje.UredjajUcenja;
import tri.novica.gfssystem.security.StudentAutentikacija;

/**
 * Grubo određen uređaj studenta za dnevnik učenja (spec podataka o učenju 4.1), redom: sesija računara u učionici (uređaj
 * prijavljen načinom {@code RACUNAR}) je {@link UredjajUcenja#UCIONICA}; klijentski nagoveštaj {@code Sec-CH-UA-Mobile: ?1}
 * ili "Mobi" u {@code User-Agent}-u je {@link UredjajUcenja#TELEFON}; bilo koje od ta dva zaglavlja inače je
 * {@link UredjajUcenja#RACUNAR}; bez oba (ili bez zahteva) uređaj se ne zna ({@code null}). Zaglavlja se samo čitaju: sam
 * User-Agent se nigde ne čuva.
 */
public final class UredjajIzZahteva {

    static final String MOBILNI_NAGOVESTAJ = "Sec-CH-UA-Mobile";
    static final String USER_AGENT = "User-Agent";

    private UredjajIzZahteva() {}

    public static UredjajUcenja odredi(HttpServletRequest req, StudentAutentikacija student) {
        if (student != null && student.racunar()) {
            return UredjajUcenja.UCIONICA;
        }
        if (req == null) {
            return null;
        }
        String mobilni = zaglavlje(req, MOBILNI_NAGOVESTAJ);
        String userAgent = zaglavlje(req, USER_AGENT);
        if ("?1".equals(mobilni) || (userAgent != null && userAgent.contains("Mobi"))) {
            return UredjajUcenja.TELEFON;
        }
        return mobilni != null || userAgent != null ? UredjajUcenja.RACUNAR : null;
    }

    /** Vrednost zaglavlja bez razmaka na krajevima; prazno zaglavlje je kao da ga nema. */
    private static String zaglavlje(HttpServletRequest req, String ime) {
        String v = req.getHeader(ime);
        if (v == null) {
            return null;
        }
        v = v.strip();
        return v.isEmpty() ? null : v;
    }
}
