package tri.novica.gfssystem.dto.ucenje;

import jakarta.validation.constraints.NotNull;
import tri.novica.gfssystem.entity.ucenje.VrstaDogadjaja;

/**
 * Događaj koji javlja front ({@code POST /public/nalog/dogadjaj}, spec podataka o učenju 4.1): samo vrste koje server ne vidi
 * sam ({@code APLIKACIJA_INSTALIRANA}, {@code APLIKACIJA}, {@code OBAVESTENJE_DODIR}); svaka druga je 400. {@code detalj} je
 * oznaka push obaveštenja i čuva se samo za {@code OBAVESTENJE_DODIR}, očišćena ({@code DnevnikUcenja.ocistiDetalj}).
 */
public record DogadjajCmd(@NotNull VrstaDogadjaja vrsta, String detalj) {
}
