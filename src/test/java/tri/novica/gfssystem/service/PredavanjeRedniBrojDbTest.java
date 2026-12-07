package tri.novica.gfssystem.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import tri.novica.gfssystem.dto.predavanje.PredavanjeDetails;
import tri.novica.gfssystem.dto.predavanje.StartPredavanjeCmd;
import tri.novica.gfssystem.dto.predavanje.UpdatePredavanjeCmd;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.service.cas.CasPodaci;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Redni broj predavanja nad pravom bazom: sledeće predavanje dobija najveći broj **svoje grupe** + 1 (ne najveći u celoj
 * bazi), a zauzet broj u grupi je 400 sa porukom, nikad 500 iz jedinstvenog ključa {@code (rb, grupa_id)}.
 */
@SpringBootTest
class PredavanjeRedniBrojDbTest {

    @Autowired PredavanjeService service;
    @Autowired JdbcTemplate jdbc;

    CasPodaci d;
    Long grupaA;
    Long grupaB;
    final List<Long> napravljena = java.util.Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void setUp() {
        d = new CasPodaci(jdbc);
        grupaA = d.grupa(2026);
        grupaB = d.grupa(2026);
    }

    @AfterEach
    void tearDown() {
        for (Long id : napravljena) jdbc.update("delete from predavanja where id = ?", id);
        d.obrisi();
    }

    private Long predavanje(Long grupa, int rb) {
        jdbc.update("insert into predavanja (predmet_id, grupa_id, rb, datum, tema, posecenost, zavrseno) values (?, ?, ?, ?, ?, 0, 1)",
                d.predmetId, grupa, rb, LocalDate.of(2026, 10, rb), "Tema " + rb);
        Long id = jdbc.queryForObject("select id from predavanja where grupa_id = ? and rb = ?", Long.class, grupa, rb);
        napravljena.add(id);
        return id;
    }

    private PredavanjeDetails zapocni(Long grupa) {
        StartPredavanjeCmd cmd = new StartPredavanjeCmd();
        cmd.setPredmetId(d.predmetId);
        cmd.setGrupaId(grupa);
        PredavanjeDetails p = service.startPredavanje(cmd);
        napravljena.add(p.getId());
        return p;
    }

    private static UpdatePredavanjeCmd rb(int rb) {
        UpdatePredavanjeCmd cmd = new UpdatePredavanjeCmd();
        cmd.setRb(rb);
        return cmd;
    }

    @Test
    void prvoPredavanjeGrupeJeBroj1IakoDrugaGrupaImaVece() {
        predavanje(grupaB, 12);
        assertEquals(1, service.sledeciRb(grupaA));
        assertEquals(1, zapocni(grupaA).getRb());
    }

    @Test
    void sledecePredavanjeJePoslednjeUGrupiPlusJedan() {
        predavanje(grupaA, 1);
        predavanje(grupaA, 2);
        predavanje(grupaA, 3);
        predavanje(grupaB, 14);   // druga grupa sa većim brojevima ne utiče
        assertEquals(4, zapocni(grupaA).getRb());
        assertEquals(5, zapocni(grupaA).getRb());
        assertEquals(15, zapocni(grupaB).getRb());
    }

    @Test
    void zauzetBrojUGrupiJe400SaPorukom() {
        predavanje(grupaA, 1);
        Long drugo = predavanje(grupaA, 2);
        SystemException e = assertThrows(SystemException.class, () -> service.updatePredavanje(drugo, rb(1)));
        assertEquals(400, e.getCode());
        assertTrue(e.getMessage().contains("već ima predavanje broj 1"), e.getMessage());
        assertEquals(2, jdbc.queryForObject("select rb from predavanja where id = ?", Integer.class, drugo));
    }

    @Test
    void istiBrojUDrugojGrupiJeDozvoljen() {
        predavanje(grupaB, 5);
        Long a = predavanje(grupaA, 1);
        assertEquals(5, service.updatePredavanje(a, rb(5)).getRb());
    }

    @Test
    void sopstveniBrojINulaVanOpsega() {
        Long a = predavanje(grupaA, 3);
        assertEquals(3, service.updatePredavanje(a, rb(3)).getRb());   // isti broj nije sudar sa samim sobom
        SystemException e = assertThrows(SystemException.class, () -> service.updatePredavanje(a, rb(0)));
        assertEquals(400, e.getCode());
    }

    @Test
    void istovremenaZapocinjanjaIsteGrupeDobijajuRazlicitBroj() throws Exception {
        predavanje(grupaA, 7);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<PredavanjeDetails>> poslovi = new ArrayList<>();
            for (int i = 0; i < 4; i++) poslovi.add(() -> zapocni(grupaA));
            List<Integer> brojevi = new ArrayList<>();
            for (Future<PredavanjeDetails> f : pool.invokeAll(poslovi)) brojevi.add(f.get().getRb());
            brojevi.sort(null);
            assertEquals(List.of(8, 9, 10, 11), brojevi);
        } finally {
            pool.shutdownNow();
        }
    }
}
