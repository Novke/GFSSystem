package tri.novica.gfssystem.repository.prijava;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tri.novica.gfssystem.entity.Student;
import tri.novica.gfssystem.entity.prijava.PozivStudenta;
import tri.novica.gfssystem.service.uzivo.TokenHash;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tabela {@code pozivi_studenata} (Flyway V35, mejl dobrodošlice) i njen repozitorijum nad pravom MySQL bazom: red se
 * čuva i učitava ({@code ddl-auto=validate} je prošao pri startu konteksta), heš tokena je jedinstven, poništavanje dira
 * samo aktivne pozive tog studenta, brisanje studenta briše i pozive (CASCADE). Sve u transakciji testa (rollback).
 */
@SpringBootTest
@Transactional
class PozivStudentaRepositoryIT {

    static final LocalDateTime SADA = LocalDateTime.of(2026, 12, 16, 12, 0, 0);

    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired PozivStudentaRepository pozivi;

    Student ana;
    Student bojan;

    @BeforeEach
    void seed() {
        ana = student("PZ1");
        bojan = student("PZ2");
    }

    Student student(String indeks) {
        Student s = new Student();
        s.setIme("Test");
        s.setPrezime("Pozivić");
        s.setIndeks(indeks + "-" + UUID.randomUUID().toString().substring(0, 6));
        s.setGodina(2026);
        em.persist(s);
        return s;
    }

    PozivStudenta poziv(Student s, LocalDateTime istice, LocalDateTime iskoriscen, LocalDateTime ponisten) {
        PozivStudenta p = new PozivStudenta();
        p.setStudentId(s.getId());
        p.setTokenHes(TokenHash.od(UUID.randomUUID().toString()));
        p.setKreiran(istice.minusDays(7));
        p.setIstice(istice);
        p.setIskoriscen(iskoriscen);
        p.setPonisten(ponisten);
        return pozivi.saveAndFlush(p);
    }

    LocalDateTime ponisten(PozivStudenta p) {
        return jdbc.queryForObject("select ponisten from pozivi_studenata where id = ?", LocalDateTime.class, p.getId());
    }

    @Test
    void cuvaIUcitavaPoHesuTokena() {
        PozivStudenta p = poziv(ana, SADA.plusDays(7), null, null);
        em.clear();
        PozivStudenta ucitan = pozivi.findByTokenHesForUpdate(p.getTokenHes()).orElseThrow();
        assertEquals(ana.getId(), ucitan.getStudentId());
        assertEquals(SADA.plusDays(7), ucitan.getIstice());
        assertEquals(SADA, ucitan.getKreiran());
        assertNull(ucitan.getIskoriscen());
        assertNull(ucitan.getPonisten());
        assertTrue(pozivi.findByTokenHesForUpdate(TokenHash.od("nepostojeci")).isEmpty());
    }

    @Test
    void hesTokenaJeJedinstven() {
        PozivStudenta p = poziv(ana, SADA.plusDays(7), null, null);
        PozivStudenta isti = new PozivStudenta();
        isti.setStudentId(bojan.getId());
        isti.setTokenHes(p.getTokenHes());
        isti.setKreiran(SADA);
        isti.setIstice(SADA.plusDays(7));
        assertThrows(DataIntegrityViolationException.class, () -> pozivi.saveAndFlush(isti));
    }

    @Test
    void ponistiAktivneDiraSamoAktivnePoziveTogStudenta() {
        PozivStudenta aktivan = poziv(ana, SADA.plusDays(3), null, null);
        PozivStudenta drugiAktivan = poziv(ana, SADA.plusDays(6), null, null);
        PozivStudenta istekao = poziv(ana, SADA.minusMinutes(1), null, null);
        PozivStudenta iskoriscen = poziv(ana, SADA.plusDays(3), SADA.minusDays(1), null);
        LocalDateTime ranije = SADA.minusDays(2);
        PozivStudenta vecPonisten = poziv(ana, SADA.plusDays(3), null, ranije);
        PozivStudenta tudji = poziv(bojan, SADA.plusDays(3), null, null);

        assertEquals(2, pozivi.ponistiAktivne(ana.getId(), SADA));

        assertEquals(SADA, ponisten(aktivan));
        assertEquals(SADA, ponisten(drugiAktivan));
        assertNull(ponisten(istekao));
        assertNull(ponisten(iskoriscen));
        assertEquals(ranije, ponisten(vecPonisten), "već poništen zadržava svoje vreme");
        assertNull(ponisten(tudji));
        assertEquals(0, pozivi.ponistiAktivne(ana.getId(), SADA), "ponovljeno je bez efekta");
    }

    @Test
    void brisanjeStudentaBrisePozive() {
        poziv(ana, SADA.plusDays(7), null, null);
        poziv(ana, SADA.minusDays(1), null, null);
        PozivStudenta tudji = poziv(bojan, SADA.plusDays(7), null, null);
        em.flush();
        em.clear();

        jdbc.update("delete from studenti where id = ?", ana.getId());

        assertEquals(0, jdbc.queryForObject("select count(*) from pozivi_studenata where student_id = ?",
                Integer.class, ana.getId()));
        assertTrue(pozivi.findById(tudji.getId()).isPresent());
    }
}
