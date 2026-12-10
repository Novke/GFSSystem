package tri.novica.gfssystem.dto.ucenje;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import tri.novica.gfssystem.entity.ucenje.RezimPosete;
import tri.novica.gfssystem.entity.ucenje.VrstaPosete;

import java.util.List;

/**
 * Sažetak posete koji šalje pregledač ({@code POST /public/nalog/poseta}, spec podataka o učenju 4.2): brojevi su zbirni za
 * celu posetu (ukupno do sada), liste su id-jevi slajdova. Ovde je samo oblik (400 {@code Neispravan zahtev.}): obavezni
 * {@code poseta} ({@code [A-Za-z0-9_-]{8,40}}), {@code vrsta} i {@code objekatId}, nijedan broj negativan, liste najviše
 * 200 elemenata (prezentacija ima najviše 200 slajdova) bez {@code null}. Sve ostalo (otvaranje u 24 h, slajdovi tuđe
 * prezentacije, vreme preko stvarnog) proverava i odseca {@code PoseteUcenja}, bez greške. Predmet i uređaj se nikad ne
 * primaju od klijenta.
 */
public record PosetaCmd(
        @NotNull @Pattern(regexp = "[A-Za-z0-9_-]{8,40}") String poseta,
        @NotNull VrstaPosete vrsta,
        @NotNull @PositiveOrZero Long objekatId,
        @PositiveOrZero Integer aktivnoSekundi,
        @PositiveOrZero Integer ukupnoSekundi,
        @PositiveOrZero Integer slajdovaUkupno,
        @Size(max = 200) List<@NotNull @PositiveOrZero Long> vidjeniSlajdovi,
        @PositiveOrZero Integer najdaljiSlajd,
        @Size(max = 200) List<@NotNull @PositiveOrZero Long> otkriveniTacni,
        RezimPosete rezim) {
}
