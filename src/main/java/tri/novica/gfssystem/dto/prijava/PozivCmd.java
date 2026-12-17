package tri.novica.gfssystem.dto.prijava;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Prijava linkom iz mejla dobrodošlice ({@code POST /public/nalog/poziv}): {@code token} iz fragmenta linka
 * ({@code /student/dobrodoslica#<token>}). Oblik i važenje proverava servis (svaki neuspeh je isti 410). {@code toString} bez tokena.
 */
public record PozivCmd(
        @NotBlank(message = "Link nije ispravan.")
        @Size(max = 64, message = "Link nije ispravan.")
        String token) {

    @Override
    public String toString() {
        return "PozivCmd[token=***]";
    }
}
