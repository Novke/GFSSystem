package tri.novica.gfssystem.service.test;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tri.novica.gfssystem.dto.test.online.DetaljiPrimerka;
import tri.novica.gfssystem.dto.test.online.DogadjajTesta;
import tri.novica.gfssystem.dto.test.online.MestoRacunara;
import tri.novica.gfssystem.dto.test.online.UredjajPrimerka;
import tri.novica.gfssystem.entity.prijava.NacinPrijave;
import tri.novica.gfssystem.entity.test.TestPrimerak;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.test.TestDogadjajRepository;
import tri.novica.gfssystem.repository.test.TestPrimerakRepository;

import java.util.List;

/**
 * Detalji primerka za raširenu karticu (spec učionica 7.3, {@code GET /test/{id}/online/primerci/{pid}/detalji}): ulazak, predaja,
 * aktivni uređaj sa naučenim mestom računara i svi događaji primerka (niz izlazaka iz prozora).
 *
 * <p>Samo čitanje, <b>bez ključeva i bez {@code obradiIstek}</b>: front ga zove dok traje test, pa ne sme da čeka iza
 * {@code RasporedMesta}, predaje ili konzole (za razliku od {@code RezultatiOnlineTesta.primerak}, koji zaključava test i obrađuje
 * istek). Istekli primerak koji još niko nije obradio vidi se kao pre isteka do sledeće konzole. Ne piše ništa. Oznaka računara ni
 * njen heš ne izlaze.
 */
@Service
@RequiredArgsConstructor
public class DetaljiOnlineTesta {

    private final TestPrimerakRepository primerakRepository;
    private final TestDogadjajRepository dogadjajRepository;
    private final NamedParameterJdbcTemplate jdbc;

    /** Primerak mora biti ovog testa, inače 404 {@value OnlineTestService#NEMA_PRIMERKA}. */
    @Transactional(readOnly = true)
    public DetaljiPrimerka primerak(Long testId, Long primerakId) {
        TestPrimerak p = primerakRepository.findById(primerakId)
                .filter(x -> x.getTestId().equals(testId))
                .orElseThrow(() -> new SystemException(OnlineTestService.NEMA_PRIMERKA, HttpStatus.NOT_FOUND));
        List<DogadjajTesta> dogadjaji = dogadjajRepository.findByPrimerakIdOrderByVremeAscIdAsc(p.getId()).stream()
                .map(d -> new DogadjajTesta(d.getVreme(), d.getVrsta(), d.getDetalj())).toList();
        return new DetaljiPrimerka(p.getId(), p.getUsao(), p.getPredato(),
                p.getNacinPredaje() == null ? null : p.getNacinPredaje().name(),
                p.getAktivniUredjajId() == null ? null : uredjaj(p.getAktivniUredjajId()), dogadjaji);
    }

    /**
     * Uređaj jednim upitom, sa mestom računara koji je uređaj obeležio ({@code oznaka_racunara_hes} = {@code racunari.oznaka_hes});
     * {@code racunar} je {@code null} kad uređaj nije RACUNAR, nema oznaku ili računar nije naučio mesto. {@code kratka} = kratka KOD
     * sesija (prijava kodom bez „Zapamti me”, podrazumevana na računaru u učionici): isto pravilo kao {@code StudentskaPrijava.kratka}
     * prijave na računaru, {@code KOD} čiji {@code istice} nije više od jednog dana posle {@code prvi_ulaz}; LTI i RACUNAR nikad.
     * Menja li se to pravilo tamo, menja se i ovde.
     */
    private UredjajPrimerka uredjaj(long uredjajId) {
        return jdbc.query("""
                SELECT u.nacin, u.opis, r.ucionica_id, c.naziv, r.red, r.kolona,
                       -- kratka KOD sesija: isto pravilo kao StudentskaPrijava.kratka (istice najviše 1 dan posle prvi_ulaz)
                       u.nacin = 'KOD' AND u.istice <= u.prvi_ulaz + INTERVAL 1 DAY AS kratka
                FROM studentski_uredjaji u
                LEFT JOIN racunari r ON r.oznaka_hes = u.oznaka_racunara_hes
                LEFT JOIN ucionice c ON c.id = r.ucionica_id
                WHERE u.id = :id""", new MapSqlParameterSource("id", uredjajId), (rs, i) -> {
            String nacin = rs.getString(1);
            Long ucionica = rs.getObject(3, Long.class);
            MestoRacunara racunar = NacinPrijave.RACUNAR.name().equals(nacin) && ucionica != null
                    ? new MestoRacunara(ucionica, rs.getString(4), rs.getInt(5), rs.getInt(6)) : null;
            return new UredjajPrimerka(nacin, rs.getString(2), racunar, rs.getBoolean(7));
        }).stream().findFirst().orElse(null);
    }
}
