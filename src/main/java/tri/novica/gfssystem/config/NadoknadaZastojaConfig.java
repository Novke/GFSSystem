package tri.novica.gfssystem.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tri.novica.gfssystem.service.test.NadoknadaZastoja;

import java.util.Map;

/**
 * Svaki zahtev na jedan online test (nastavnik {@code /test/{id}/online/**}, {@code /test/{id}/fajl/**} i objava, student
 * {@code /public/nalog/testovi/{testId}/**}) prvo osveži otkucaj smene i, posle zastoja servera, pomeri rok
 * ({@link NadoknadaZastoja#proveri}). Presretač radi posle Spring Security-ja i pre kontrolera, dakle van transakcije
 * servisa: servis tek posle toga čita smenu i procenjuje istek. Greška nadoknade se beleži i ne obara zahtev (servis tada
 * ne proglašava istek dok je otkucaj star). U web-slice testovima ({@code @WebMvcTest}) bean nadoknade ne postoji, pa
 * presretača nema.
 */
@Configuration
@RequiredArgsConstructor
@Slf4j
public class NadoknadaZastojaConfig implements WebMvcConfigurer {

    private final ObjectProvider<NadoknadaZastoja> nadoknada;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        NadoknadaZastoja n = nadoknada.getIfAvailable();
        if (n == null) return;
        registry.addInterceptor(new Presretac(n))
                .addPathPatterns("/test/*/online", "/test/*/online/**", "/test/*/objava", "/test/*/fajl/**",
                        "/public/nalog/testovi/*", "/public/nalog/testovi/*/**");
    }

    /** Id testa iz putanje ({@code id} kod nastavnika, {@code testId} kod studenta). */
    static final class Presretac implements HandlerInterceptor {
        private final NadoknadaZastoja nadoknada;

        Presretac(NadoknadaZastoja nadoknada) {
            this.nadoknada = nadoknada;
        }

        @Override
        public boolean preHandle(HttpServletRequest zahtev, HttpServletResponse odgovor, Object handler) {
            if (!nadoknada.aktivna()) return true;
            Long testId = testId(zahtev);
            if (testId == null) return true;
            try {
                nadoknada.proveri(testId);
            } catch (RuntimeException e) {
                log.warn("Nadoknada zastoja nije proverena: test={}", testId, e);
            }
            return true;
        }

        static Long testId(HttpServletRequest zahtev) {
            Object v = zahtev.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
            if (!(v instanceof Map<?, ?> m)) return null;
            Object id = m.containsKey("testId") ? m.get("testId") : m.get("id");
            if (!(id instanceof String s) || s.isEmpty() || s.length() > 18 || !s.chars().allMatch(Character::isDigit)) return null;
            return Long.parseLong(s);
        }
    }
}
