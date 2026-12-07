package tri.novica.gfssystem.utility;

import org.springframework.http.HttpStatus;
import tri.novica.gfssystem.exceptions.SystemException;

import java.time.LocalDate;

/**
 * Oznaka "priprema za ispit" na prezentaciji ({@code prezentacije.ispit} i {@code ispit_datum}, V31): naziv ispita 1-80
 * znakova posle trimovanja (npr. "1. kolokvijum"), datum nije obavezan i postoji samo uz naziv. {@code null} naziv uklanja
 * oznaku (tada i datum mora biti {@code null}).
 */
public final class Ispit {

    public static final int MAX_NAZIV = 80;
    public static final String NEISPRAVAN_NAZIV = "Naziv ispita mora imati od 1 do 80 znakova.";
    public static final String DATUM_BEZ_ISPITA = "Datum ispita ide samo uz naziv ispita.";
    public static final String NEISPRAVAN_DATUM = "Datum ispita mora biti između 2000. i 2100. godine.";

    private Ispit() {
    }

    /** Proverena oznaka: {@code ispit} trimovan ili {@code null}, {@code datum} samo uz ispit. */
    public record Oznaka(String ispit, LocalDate datum) {
    }

    /**
     * {@code ispit} se trimuje; prazan ili duži od {@value #MAX_NAZIV} znakova (code point-a) je 400 {@value #NEISPRAVAN_NAZIV};
     * datum bez ispita je 400 {@value #DATUM_BEZ_ISPITA}; datum van 2000-2100 je 400 {@value #NEISPRAVAN_DATUM} (kolona je
     * {@code date}, a Klod ili ručno poslat zahtev može da pošalje bilo šta).
     */
    public static Oznaka proveri(String ispit, LocalDate datum) {
        if (ispit == null) {
            if (datum != null) {
                throw new SystemException(DATUM_BEZ_ISPITA, HttpStatus.BAD_REQUEST);
            }
            return new Oznaka(null, null);
        }
        String naziv = ispit.strip();
        if (naziv.isEmpty() || naziv.codePointCount(0, naziv.length()) > MAX_NAZIV) {
            throw new SystemException(NEISPRAVAN_NAZIV, HttpStatus.BAD_REQUEST);
        }
        if (datum != null && (datum.getYear() < 2000 || datum.getYear() > 2100)) {
            throw new SystemException(NEISPRAVAN_DATUM, HttpStatus.BAD_REQUEST);
        }
        return new Oznaka(naziv, datum);
    }
}
