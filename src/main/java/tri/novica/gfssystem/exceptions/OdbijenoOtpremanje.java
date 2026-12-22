package tri.novica.gfssystem.exceptions;

import org.springframework.http.HttpStatus;

/** Fajl sa pogrešnim pečatom (409). Transakcija se ipak potvrđuje ({@code noRollbackFor}): pokušaj mora da ostane u dnevniku primerka. */
public class OdbijenoOtpremanje extends SystemException {

    public OdbijenoOtpremanje(String poruka) {
        super(poruka, HttpStatus.CONFLICT);
    }
}
