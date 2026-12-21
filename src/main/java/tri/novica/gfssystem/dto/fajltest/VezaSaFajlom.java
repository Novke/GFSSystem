package tri.novica.gfssystem.dto.fajltest;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import tri.novica.gfssystem.dto.test.online.StudentKratko;

/** Drugi student sa kojim je rad povezan preko pečata, i ko je čiji fajl otpremio. U JSON-u su polja studenta i {@code smer} u istom objektu. */
public record VezaSaFajlom(@JsonUnwrapped StudentKratko student, Smer smer) {

    public enum Smer { OTPREMIO_NJEGOV, ON_OTPREMIO_MOJ }
}
