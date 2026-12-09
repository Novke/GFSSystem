package tri.novica.gfssystem.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tri.novica.gfssystem.utility.KlijentIp;

import java.io.IOException;

/**
 * Sesija RACUNAR (student prijavljen na računaru u učionici preko {@code /test}) vidi <b>samo test</b>: posle
 * {@link GfsAutentikacijaFilter}-a, a pre pravila pristupa, zahtev studenta čiji je uređaj RACUNAR prolazi samo kad ga
 * {@link PristupMatrica#racunarDozvoljeno()} pušta; inače 403 {@value #SAMO_TEST}, bez dolaska do kontrolera. Jedno mesto i
 * fail-closed: nov STUDENT endpoint je zabranjen RACUNAR-u dok se ne doda na listu u {@link PristupMatrica}.
 * <p>
 * Nastavnik ima prednost ({@link GfsAutentikacijaFilter}), pa nastavnička sesija na istom pregledaču ovde ne prolazi kroz
 * ograničenje. Nije Spring bean (lanac ga pravi sam, da ga Boot ne registruje još jednom kao servlet filter); greška iz već
 * puštenog zahteva (ERROR dispatch) se ne filtrira ({@link OncePerRequestFilter}).
 */
@Slf4j
public class RacunarSamoTestFilter extends OncePerRequestFilter {

    public static final String SAMO_TEST = "Na računaru je dostupan samo test.";

    private final RequestMatcher dozvoljeno = PristupMatrica.racunarDozvoljeno();

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain lanac)
            throws ServletException, IOException {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a instanceof StudentAutentikacija s && s.racunar() && !dozvoljeno.matches(req)) {
            log.info("Sesija RACUNAR odbijena: {} {}, student={}, ip={}", req.getMethod(), req.getRequestURI(), s.studentId(),
                    KlijentIp.iz(req));
            JsonGreske.posalji(res, 403, SAMO_TEST);
            return;
        }
        lanac.doFilter(req, res);
    }
}
