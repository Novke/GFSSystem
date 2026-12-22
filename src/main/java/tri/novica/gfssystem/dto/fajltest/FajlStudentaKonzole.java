package tri.novica.gfssystem.dto.fajltest;

import com.fasterxml.jackson.annotation.JsonProperty;
import tri.novica.gfssystem.entity.fajltest.PecatStanje;
import java.time.LocalDateTime;

/**
 * @param otpremioTudji ovaj student je otpremao fajl drugog studenta, ili mu je neki fajl {@code MESANO}
 * @param njegovFajlKodDrugog fajl ili pečat ovog studenta nađen je u otpremanju drugog studenta
 */
public record FajlStudentaKonzole(LocalDateTime preuzet, LocalDateTime otpremljeno, int brojOtpremanja, PecatStanje pecat,
                                  boolean otpremioTudji, boolean njegovFajlKodDrugog, boolean bezPecataDozvoljeno) {

    /** @deprecated ne kaže ko je otpremio čiji fajl; ostaje dok front ne pređe na {@code otpremioTudji} i {@code njegovFajlKodDrugog}. */
    @Deprecated
    @JsonProperty("pokusajTudjeg")
    public boolean pokusajTudjeg() {
        return otpremioTudji || njegovFajlKodDrugog;
    }
}
