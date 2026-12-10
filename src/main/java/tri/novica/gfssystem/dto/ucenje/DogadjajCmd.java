package tri.novica.gfssystem.dto.ucenje;

import jakarta.validation.constraints.NotNull;
import tri.novica.gfssystem.entity.ucenje.VrstaDogadjaja;

/**
 * Događaj koji javlja front ({@code POST /public/nalog/dogadjaj}, spec podataka o učenju 4.1): samo vrste koje server ne vidi
 * sam ({@code APLIKACIJA_INSTALIRANA}, {@code APLIKACIJA}, {@code OBAVESTENJE_DODIR}); svaka druga je 400. {@code detalj} je
 * vrsta reda zvona studenta iz push poruke ({@code PushPoruka.vrsta}, ime enuma {@code VrstaStudentskogObavestenja}) malim
 * slovima, jer service worker šalje {@code data.vrsta.toLowerCase()} (npr. {@code otkazan_cas}); čuva se samo za
 * {@code OBAVESTENJE_DODIR}, očišćena ({@code DnevnikUcenja.ocistiDetalj} propušta samo {@code [a-z0-9_-]}, pa bi ime
 * velikim slovima otpalo).
 */
public record DogadjajCmd(@NotNull VrstaDogadjaja vrsta, String detalj) {
}
