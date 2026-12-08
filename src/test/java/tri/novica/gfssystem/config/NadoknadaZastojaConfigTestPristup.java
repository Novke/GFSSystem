package tri.novica.gfssystem.config;

import jakarta.servlet.http.HttpServletRequest;

/** Pristup paketnom delu presretača nadoknade zastoja iz testa u drugom paketu. */
public final class NadoknadaZastojaConfigTestPristup {
    private NadoknadaZastojaConfigTestPristup() {}

    public static Long testId(HttpServletRequest zahtev) {
        return NadoknadaZastojaConfig.Presretac.testId(zahtev);
    }
}
