package tri.novica.gfssystem.service.ucionica;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tri.novica.gfssystem.entity.ucionica.Ucionica;
import tri.novica.gfssystem.repository.ucionica.UcionicaRepository;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Učionice i računari nad pravom MySQL bazom (Flyway, kao CI; spec učionica 4. i 5.6). Bez {@code @Transactional}: svaki poziv
 * servisa se commit-uje, test čisti za sobom (glavnu učionicu ne dira).
 */
@SpringBootTest
@AutoConfigureMockMvc
class UcioniceDbTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired UcionicaRepository ucionice;
    @Autowired PlatformTransactionManager transakcije;

    /** V34 posadi glavnu učionicu (5 × 3) i doda kolonu oznake računara uređaju; entitet i zaključavanje čitaju isti red. */
    @Test
    void posadjenaGlavnaUcionica() {
        Map<String, Object> prva = jdbc.queryForMap("select id, naziv, redovi, kolone from ucionice order by id limit 1");
        assertEquals("Glavna učionica", prva.get("naziv"));
        assertEquals(5, ((Number) prva.get("redovi")).intValue());
        assertEquals(3, ((Number) prva.get("kolone")).intValue());

        Map<String, Object> kolona = jdbc.queryForMap("""
                select column_type, is_nullable from information_schema.columns
                where table_schema = database() and table_name = 'studentski_uredjaji' and column_name = 'oznaka_racunara_hes'""");
        assertEquals("char(64)", kolona.get("column_type"));
        assertEquals("YES", kolona.get("is_nullable"));

        long id = ((Number) prva.get("id")).longValue();
        Ucionica zakljucana = new TransactionTemplate(transakcije).execute(s -> ucionice.findByIdForUpdate(id).orElseThrow());
        assertEquals("Glavna učionica", zakljucana.getNaziv());
        assertEquals(5, zakljucana.getRedovi());
        assertEquals(3, zakljucana.getKolone());
        Ucionica prvaZakljucana = new TransactionTemplate(transakcije).execute(s -> ucionice.findAllForUpdate().getFirst());
        assertEquals(id, prvaZakljucana.getId());
    }
}
