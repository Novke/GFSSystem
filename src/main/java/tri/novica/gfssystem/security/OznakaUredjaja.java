package tri.novica.gfssystem.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tri.novica.gfssystem.service.uzivo.TokenHash;
import tri.novica.gfssystem.utility.TokenGenerator;

import java.time.Duration;

/**
 * Oznaka pregledača {@code gfs_uredjaj} ({@link Kolacici#UREDJAJ}; spec učionica 6): po njoj računar u učionici pamti svoje mesto.
 * Isti kolačić koji čekiranje postavlja telefonu (32 znaka iz {@link TokenGenerator}, nije vezan za studenta, odjava ga ne
 * briše); u bazi je samo {@link TokenHash#od SHA-256}. Obnavlja se na zahtevu sa strane /test i na ulasku sesijom RACUNAR, pa
 * računar koji se koristi bar jednom u 400 dana ne gubi oznaku. Vrednost i heš se nikad ne loguju i ne izlaze u DTO-u.
 */
@Component
@RequiredArgsConstructor
public class OznakaUredjaja {

    /** {@code Max-Age=34560000}: granica trajanja kolačića u Chrome-u i Edge-u. */
    public static final Duration TRAJE = Duration.ofDays(400);

    private final TokenGenerator tokenGenerator;

    /**
     * Postojeća ispravna vrednost ({@link TokenGenerator#FORMAT}) ili nova; uvek se ponovo postavi na {@link #TRAJE}
     * ({@code HttpOnly; SameSite=Lax; Path=/}, {@code Secure} na HTTPS-u). Vraća njen heš.
     */
    public String obnovi(HttpServletRequest req, HttpServletResponse res) {
        String vrednost = Kolacici.procitaj(req, Kolacici.UREDJAJ)
                .filter(v -> TokenGenerator.FORMAT.matcher(v).matches())
                .orElseGet(tokenGenerator::novi);
        Kolacici.postavi(req, res, Kolacici.UREDJAJ, vrednost, TRAJE, "Lax");
        return TokenHash.od(vrednost);
    }
}
