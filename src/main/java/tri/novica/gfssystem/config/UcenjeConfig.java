package tri.novica.gfssystem.config;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tri.novica.gfssystem.service.ucenje.DnevnikUcenja;
import tri.novica.gfssystem.service.ucenje.NalogPresretac;

import java.time.Clock;

/**
 * Registruje {@link NalogPresretac} (događaj {@code NALOG} podataka o učenju) na {@code /public/nalog/**}. Presretač nije bean:
 * u web-slice testovima ({@code @WebMvcTest}) {@link DnevnikUcenja} ne postoji, pa ni presretača nema (obrazac
 * {@link NadoknadaZastojaConfig}).
 */
@Configuration
@RequiredArgsConstructor
public class UcenjeConfig implements WebMvcConfigurer {

    private final ObjectProvider<DnevnikUcenja> dnevnik;
    private final ObjectProvider<Clock> clock;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        DnevnikUcenja d = dnevnik.getIfAvailable();
        Clock c = clock.getIfAvailable();
        if (d == null || c == null) return;
        registry.addInterceptor(new NalogPresretac(d, c)).addPathPatterns("/public/nalog/**");
    }
}
