package tri.novica.gfssystem.repository.fajlovi;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import tri.novica.gfssystem.entity.fajlovi.FajlPrezentacije;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface FajlPrezentacijeRepository extends JpaRepository<FajlPrezentacije, Long> {

    /**
     * Prezentacija koju nalog otvara: {@code odrzana} je prvo završeno izvođenje sa grupama studenta (pravilo a), a
     * {@code null} za pripremu za ispit koja tim grupama još nije održana (pravilo b).
     */
    interface Otvorena {
        Long getPrezentacijaId();

        LocalDateTime getOdrzana();
    }

    List<FajlPrezentacije> findAllByPrezentacijaIdOrderByRbAscIdAsc(Long prezentacijaId);

    List<FajlPrezentacije> findAllBySlajdId(Long slajdId);

    long countByPrezentacijaId(Long prezentacijaId);

    /** Broj fajlova po prezentaciji, jednim upitom za celu listu: redovi {@code [prezentacijaId, broj]}, bez redova sa 0. */
    @Query("select f.prezentacija.id, count(f) from FajlPrezentacije f where f.prezentacija.id in :ids group by f.prezentacija.id")
    List<Object[]> brojPoPrezentaciji(@Param("ids") Collection<Long> ids);

    boolean existsByMedijId(String medijId);

    /** Najveći {@code rb} u prezentaciji, 0 kad nema fajlova (novi fajl dobija max + 1). */
    @Query("select coalesce(max(f.rb), 0) from FajlPrezentacije f where f.prezentacija.id = :prezentacijaId")
    int najveciRb(@Param("prezentacijaId") Long prezentacijaId);

    /**
     * Fajlovi koda predavanja: prezentacije izvođene na predavanju, fajl bez slajda ili sa slajdom koji je prikazan nekom
     * izvođenju tog predavanja. Redosled: prezentacija po prvom početku izvođenja, pa {@code rb}, pa id.
     */
    @Query(value = """
            SELECT f.* FROM fajlovi_prezentacije f
            JOIN (SELECT i.prezentacija_id AS pid, MIN(i.pocetak) AS prvi FROM izvodjenja i
                  WHERE i.predavanje_id = :predavanjeId GROUP BY i.prezentacija_id) x ON x.pid = f.prezentacija_id
            WHERE f.slajd_id IS NULL
               OR EXISTS (SELECT 1 FROM slajdovi_izvodjenja si JOIN izvodjenja i2 ON i2.id = si.izvodjenje_id
                          WHERE si.slajd_id = f.slajd_id AND i2.predavanje_id = :predavanjeId)
            ORDER BY x.prvi, f.prezentacija_id, f.rb, f.id""", nativeQuery = true)
    List<FajlPrezentacije> zaPredavanje(@Param("predavanjeId") Long predavanjeId);

    /** Fajlovi koda izvođenja bez predavanja: prezentacija tog izvođenja, ista pravila za slajd kao {@link #zaPredavanje}. */
    @Query(value = """
            SELECT f.* FROM fajlovi_prezentacije f
            JOIN izvodjenja i ON i.prezentacija_id = f.prezentacija_id AND i.id = :izvodjenjeId
            WHERE f.slajd_id IS NULL
               OR EXISTS (SELECT 1 FROM slajdovi_izvodjenja si WHERE si.slajd_id = f.slajd_id AND si.izvodjenje_id = i.id)
            ORDER BY f.rb, f.id""", nativeQuery = true)
    List<FajlPrezentacije> zaIzvodjenje(@Param("izvodjenjeId") Long izvodjenjeId);

    /** Da li je fajl na spisku nekog važećeg koda predavanja (kod ne istekao, predavanje nije završeno). */
    @Query(value = """
            SELECT COUNT(*) FROM fajlovi_prezentacije f
            JOIN kodovi_fajlova k ON k.aktivan_kod IS NOT NULL AND k.vazi_do > :sada AND k.predavanje_id IS NOT NULL
            JOIN predavanja p ON p.id = k.predavanje_id AND COALESCE(p.zavrseno, 0) = 0
            WHERE f.id = :fajlId
              AND EXISTS (SELECT 1 FROM izvodjenja i WHERE i.predavanje_id = k.predavanje_id AND i.prezentacija_id = f.prezentacija_id)
              AND (f.slajd_id IS NULL
                   OR EXISTS (SELECT 1 FROM slajdovi_izvodjenja si JOIN izvodjenja i2 ON i2.id = si.izvodjenje_id
                              WHERE si.slajd_id = f.slajd_id AND i2.predavanje_id = k.predavanje_id))""", nativeQuery = true)
    long naKoduPredavanja(@Param("fajlId") Long fajlId, @Param("sada") LocalDateTime sada);

    /** Isto za važeće kodove izvođenja bez predavanja (izvođenje je AKTIVNO). */
    @Query(value = """
            SELECT COUNT(*) FROM fajlovi_prezentacije f
            JOIN kodovi_fajlova k ON k.aktivan_kod IS NOT NULL AND k.vazi_do > :sada AND k.izvodjenje_id IS NOT NULL
            JOIN izvodjenja i ON i.id = k.izvodjenje_id AND i.status = 'AKTIVNO' AND i.prezentacija_id = f.prezentacija_id
            WHERE f.id = :fajlId
              AND (f.slajd_id IS NULL
                   OR EXISTS (SELECT 1 FROM slajdovi_izvodjenja si WHERE si.slajd_id = f.slajd_id AND si.izvodjenje_id = i.id))""",
            nativeQuery = true)
    long naKoduIzvodjenja(@Param("fajlId") Long fajlId, @Param("sada") LocalDateTime sada);

    /** Kao {@link #naKoduPredavanja}, ali samo kod predavanja čija je grupa među {@code grupe} (mejl uživo: studenti te grupe). */
    @Query(value = """
            SELECT COUNT(*) FROM fajlovi_prezentacije f
            JOIN kodovi_fajlova k ON k.aktivan_kod IS NOT NULL AND k.vazi_do > :sada AND k.predavanje_id IS NOT NULL
            JOIN predavanja p ON p.id = k.predavanje_id AND COALESCE(p.zavrseno, 0) = 0 AND p.grupa_id IN (:grupe)
            WHERE f.id = :fajlId
              AND EXISTS (SELECT 1 FROM izvodjenja i WHERE i.predavanje_id = k.predavanje_id AND i.prezentacija_id = f.prezentacija_id)
              AND (f.slajd_id IS NULL
                   OR EXISTS (SELECT 1 FROM slajdovi_izvodjenja si JOIN izvodjenja i2 ON i2.id = si.izvodjenje_id
                              WHERE si.slajd_id = f.slajd_id AND i2.predavanje_id = k.predavanje_id))""", nativeQuery = true)
    long naKoduPredavanjaZaGrupe(@Param("fajlId") Long fajlId, @Param("sada") LocalDateTime sada,
                                 @Param("grupe") Collection<Long> grupe);

    /** Kao {@link #naKoduIzvodjenja}, ali samo izvođenje čija je grupa među {@code grupe} (izvođenje bez grupe nikad). */
    @Query(value = """
            SELECT COUNT(*) FROM fajlovi_prezentacije f
            JOIN kodovi_fajlova k ON k.aktivan_kod IS NOT NULL AND k.vazi_do > :sada AND k.izvodjenje_id IS NOT NULL
            JOIN izvodjenja i ON i.id = k.izvodjenje_id AND i.status = 'AKTIVNO' AND i.prezentacija_id = f.prezentacija_id
                             AND i.grupa_id IN (:grupe)
            WHERE f.id = :fajlId
              AND (f.slajd_id IS NULL
                   OR EXISTS (SELECT 1 FROM slajdovi_izvodjenja si WHERE si.slajd_id = f.slajd_id AND si.izvodjenje_id = i.id))""",
            nativeQuery = true)
    long naKoduIzvodjenjaZaGrupe(@Param("fajlId") Long fajlId, @Param("sada") LocalDateTime sada,
                                 @Param("grupe") Collection<Long> grupe);

    /** Da li prezentacija ima završeno izvođenje sa nekom od grupa (pravilo naloga). */
    @Query(value = """
            SELECT COUNT(*) FROM izvodjenja i
            WHERE i.prezentacija_id = :prezentacijaId AND i.status = 'ZAVRSENO' AND i.grupa_id IN (:grupe)""", nativeQuery = true)
    long zavrsenaZaGrupe(@Param("prezentacijaId") Long prezentacijaId, @Param("grupe") Collection<Long> grupe);

    /**
     * Fajlovi prezentacija predmeta koje pravilo naloga otvara: (a) završeno izvođenje sa nekom od {@code grupe} ili
     * (b) priprema za ispit koja se vidi ({@link #PRIPREMA_VIDLJIVA}, i neodržana). Redosled
     * {@value #NALOG_REDOSLED}, pa {@code rb}, pa id.
     */
    @Query(value = """
            SELECT f.* FROM fajlovi_prezentacije f
            JOIN prezentacije pz ON pz.id = f.prezentacija_id AND pz.predmet_id = :predmetId
            LEFT JOIN (SELECT i.prezentacija_id AS pid, MIN(i.pocetak) AS odrzana FROM izvodjenja i
                       WHERE i.status = 'ZAVRSENO' AND i.grupa_id IN (:grupe) GROUP BY i.prezentacija_id) x ON x.pid = pz.id
            WHERE x.pid IS NOT NULL OR""" + " " + PRIPREMA_VIDLJIVA + " ORDER BY " + NALOG_REDOSLED + ", f.rb, f.id",
            nativeQuery = true)
    List<FajlPrezentacije> zaNalog(@Param("predmetId") Long predmetId, @Param("grupe") Collection<Long> grupe);

    /**
     * Prezentacije predmeta sa bar jednim fajlom koje pravilo naloga otvara (kao {@link #zaNalog}), istim redom:
     * {@code odrzana} je {@code null} za pripremu za ispit koja grupama studenta još nije održana.
     */
    @Query(value = """
            SELECT pz.id AS prezentacijaId, x.odrzana AS odrzana
            FROM prezentacije pz
            LEFT JOIN (SELECT i.prezentacija_id AS pid, MIN(i.pocetak) AS odrzana FROM izvodjenja i
                       WHERE i.status = 'ZAVRSENO' AND i.grupa_id IN (:grupe) GROUP BY i.prezentacija_id) x ON x.pid = pz.id
            WHERE pz.predmet_id = :predmetId
              AND EXISTS (SELECT 1 FROM fajlovi_prezentacije f WHERE f.prezentacija_id = pz.id)
              AND (x.pid IS NOT NULL OR""" + " " + PRIPREMA_VIDLJIVA + ") ORDER BY " + NALOG_REDOSLED, nativeQuery = true)
    List<Otvorena> otvorene(@Param("predmetId") Long predmetId, @Param("grupe") Collection<Long> grupe);

    /**
     * Redosled prezentacija na nalogu (spec materijala, odeljak 6): održane od najnovije (pa id opadajuće, kao pre V31),
     * zatim neodržane pripreme po datumu ispita (bez datuma na kraju), pa id rastuće.
     */
    String NALOG_REDOSLED = "x.pid IS NULL, x.odrzana DESC, "
            + "CASE WHEN x.pid IS NULL THEN pz.ispit_datum IS NULL END, CASE WHEN x.pid IS NULL THEN pz.ispit_datum END, "
            + "CASE WHEN x.pid IS NULL THEN pz.id END, pz.id DESC";

    /**
     * Najavljen, neotkazan ispit predmeta prezentacije {@code pz} za neku od grupa {@code :grupe}, sa testom tipa pripreme
     * ({@code pz.ispit_tip_testa_id}); aliasi {@code ii} (ispit) i {@code it} (test ispita). Zakazivanje ispita, {@code T14}.
     */
    String ZAKAZAN_ISPIT = "ii.predmet_id = pz.predmet_id AND ii.grupa_id IN (:grupe) AND ii.najavljen IS NOT NULL "
            + "AND ii.otkazan IS NULL AND it.tip_testa_id = pz.ispit_tip_testa_id";

    /**
     * <b>Jedino pravilo „priprema za ispit se vidi” (pravilo b, {@code T14})</b>: prezentacija ima oznaku {@code ispit} i (bez tipa
     * testa) odmah, ili (sa tipom) kad postoji {@value #ZAKAZAN_ISPIT}; ostaje i kad ispit prođe, nestaje samo kad se jedini
     * takav ispit otkaže.
     */
    String PRIPREMA_VIDLJIVA = "(pz.ispit IS NOT NULL AND (pz.ispit_tip_testa_id IS NULL OR EXISTS (SELECT 1 FROM ispiti ii "
            + "JOIN ispit_testovi it ON it.ispit_id = ii.id WHERE " + ZAKAZAN_ISPIT + ")))";

    /**
     * Id zakazanog ispita pripreme sa tipom, iz kog idu i naziv i datum: najbliži od {@code :danas}, pa ispit kome datum još nije
     * upisan, inače poslednji održan; {@code NULL} kad ga nema.
     */
    String ZAKAZAN_ISPIT_ID = "(SELECT ii.id FROM ispiti ii JOIN ispit_testovi it ON it.ispit_id = ii.id WHERE " + ZAKAZAN_ISPIT
            + " ORDER BY CASE WHEN ii.datum >= :danas THEN 0 WHEN ii.datum IS NULL THEN 1 ELSE 2 END, "
            + "CASE WHEN ii.datum >= :danas THEN ii.datum END, ii.datum DESC, ii.id LIMIT 1)";

    /** Naziv i datum istog zakazanog ispita. */
    interface ZakazanIspit {
        String getNaziv();

        LocalDate getDatum();
    }

    /** Da li se priprema {@code prezentacijaId} vidi grupama {@code grupe} po pravilu b. */
    @Query(value = "SELECT COUNT(*) FROM prezentacije pz WHERE pz.id = :prezentacijaId AND " + PRIPREMA_VIDLJIVA,
            nativeQuery = true)
    long pripremaVidljiva(@Param("prezentacijaId") Long prezentacijaId, @Param("grupe") Collection<Long> grupe);

    /** Zakazan ispit pripreme sa tipom za grupe studenta ({@link #ZAKAZAN_ISPIT_ID}). */
    @Query(value = "SELECT zi.naziv AS naziv, zi.datum AS datum FROM prezentacije pz JOIN ispiti zi ON zi.id = " + ZAKAZAN_ISPIT_ID
            + " WHERE pz.id = :prezentacijaId", nativeQuery = true)
    Optional<ZakazanIspit> zakazanIspit(@Param("prezentacijaId") Long prezentacijaId, @Param("grupe") Collection<Long> grupe,
                                        @Param("danas") LocalDate danas);

    /** Nastavniku: postoji li za pripremu sa tipom najavljen, neotkazan ispit tog tipa u predmetu (bilo koje grupe). */
    @Query(value = """
            SELECT COUNT(*) FROM prezentacije pz JOIN ispiti ii ON ii.predmet_id = pz.predmet_id
            JOIN ispit_testovi it ON it.ispit_id = ii.id AND it.tip_testa_id = pz.ispit_tip_testa_id
            WHERE pz.id = :prezentacijaId AND ii.najavljen IS NOT NULL AND ii.otkazan IS NULL""", nativeQuery = true)
    long zakazanIspitPripreme(@Param("prezentacijaId") Long prezentacijaId);
}
