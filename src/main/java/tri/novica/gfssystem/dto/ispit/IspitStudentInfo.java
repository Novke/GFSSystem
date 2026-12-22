package tri.novica.gfssystem.dto.ispit;

import tri.novica.gfssystem.entity.ispit.IzvorNaIspitu;

import java.time.LocalDateTime;
import java.util.List;

/** Red spiska ispita za nastavnika: smena ({@code null} = bez smene), testovi ispita koje polaže, primerci u napravljenim testovima. */
public record IspitStudentInfo(Long studentId, String ime, String prezime, String indeks, Integer godina, Long smenaId,
                               List<Long> testIds, IzvorNaIspitu izvor, LocalDateTime prijavljen, List<PrimerakIspita> primerci) {
}
