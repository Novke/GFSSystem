package tri.novica.gfssystem.dto.ispit;

import java.time.LocalDate;
import java.util.List;

/**
 * Ispit na nalogu studenta. Nikad ne nosi grupu testa, tuđa imena ni broj prijavljenih. {@code smena} ({@code "10:10"}) tek posle
 * objave rasporeda; {@code mesto} = mesto njegove smene, inače ispita; {@code napomenaPrijave} samo uz {@code prijava}.
 */
public record IspitStudenta(Long id, String naziv, String predmet, LocalDate datum, String mesto, String napomena, boolean otkazan,
                            List<TestIspitaStudenta> testovi, boolean naSpisku, List<Long> mojiTestovi, String smena,
                            PrijavaIspita prijava, String napomenaPrijave) {

    public static final String NAPOMENA_PRIJAVE = "Ova prijava ne zamenjuje zvaničnu prijavu ispita na fakultetu.";
}
