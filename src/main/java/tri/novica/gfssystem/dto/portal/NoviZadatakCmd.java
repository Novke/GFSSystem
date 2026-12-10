package tri.novica.gfssystem.dto.portal;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import tri.novica.gfssystem.entity.ucenje.RazlogIzvlacenja;

/**
 * Zadatak za vežbanje: tip (list otvoren grupi studenta), nivo 1-3 ({@code null} = svi nivoi) i {@code novi}: {@code true}
 * je dugme "Novi zadatak" (uvek novo izvlačenje); bez njega se vraća netaknut pokušaj istog tipa i nivoa iz poslednjih 10
 * minuta, ako postoji. {@code razlog} (spec podataka o učenju 4.3) kaže zašto je front tražio zadatak i upisuje se samo uz
 * novo izvlačenje; bez njega je {@code NOVI} kad je {@code novi=true}, inače nepoznat. Nepoznata vrednost je nečitljiv JSON (400).
 */
public record NoviZadatakCmd(@NotNull(message = "Izaberi tip zadatka.") Long tipId,
                             @Min(value = 1, message = "Nivo je od 1 do 3.") @Max(value = 3, message = "Nivo je od 1 do 3.") Integer nivo,
                             Boolean novi,
                             RazlogIzvlacenja razlog) {

    public NoviZadatakCmd(Long tipId, Integer nivo) {
        this(tipId, nivo, null, null);
    }

    public NoviZadatakCmd(Long tipId, Integer nivo, Boolean novi) {
        this(tipId, nivo, novi, null);
    }
}
