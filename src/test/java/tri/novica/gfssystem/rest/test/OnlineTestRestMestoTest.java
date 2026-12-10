package tri.novica.gfssystem.rest.test;

import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PessimisticLockException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tri.novica.gfssystem.dto.test.online.*;
import tri.novica.gfssystem.service.test.DetaljiOnlineTesta;
import tri.novica.gfssystem.service.test.OnlineTestService;
import tri.novica.gfssystem.service.test.RasporedMesta;
import tri.novica.gfssystem.service.test.RezultatiOnlineTesta;

import java.util.List;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Mesto na testu u {@link OnlineTestRest} (spec učionica 7.1): greške baze iz {@code RasporedMesta} (zastoj, isteklo čekanje,
 * jedinstveni ključ) su 409 {@value RasporedMesta#MESTO_SE_MENJA} samo na dve nove putanje; ostale metode kontrolera i ostale
 * neočekivane greške idu globalnim putem (500). Neuspela potvrda indeksa nije HTTP greška nego {@code potvrda.greska} uz 200.
 */
@WebMvcTest(OnlineTestRest.class)
class OnlineTestRestMestoTest {

    static final String TELO = "{\"ucionicaId\":1,\"red\":2,\"kolona\":3}";
    static final KonzolaTesta KONZOLA = new KonzolaTesta(5L, StanjeOnline.U_TOKU, null, 0L, 10, 1, 0, 3, List.of(), true, 1, 30, null);

    @Autowired MockMvc mvc;
    @MockitoBean OnlineTestService service;
    @MockitoBean RezultatiOnlineTesta rezultati;
    @MockitoBean RasporedMesta raspored;
    @MockitoBean DetaljiOnlineTesta detalji;

    @Test
    void postavljanjeIUklanjanje() throws Exception {
        when(raspored.postavi(5L, 9L, new MestoCmd(1L, 2, 3, null, null))).thenReturn(new PostavljenoMesto(KONZOLA, null));
        mvc.perform(put("/test/5/online/primerci/9/mesto").contentType(MediaType.APPLICATION_JSON).content(TELO))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.konzola.testId").value(5))
           .andExpect(jsonPath("$.potvrda").value(nullValue()));

        when(raspored.ukloni(5L, 9L)).thenReturn(KONZOLA);
        mvc.perform(delete("/test/5/online/primerci/9/mesto"))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.testId").value(5))
           .andExpect(jsonPath("$.stanje").value("U_TOKU"));
    }

    /** Neuspela potvrda posle upisa mesta: 200, konzola i poruka u {@code potvrda.greska}. */
    @Test
    void neuspelaPotvrdaJe200() throws Exception {
        when(raspored.postavi(eq(5L), eq(9L), any()))
                .thenReturn(new PostavljenoMesto(KONZOLA, new PotvrdaMesta("Student još nije ušao u test.")));
        mvc.perform(put("/test/5/online/primerci/9/mesto").contentType(MediaType.APPLICATION_JSON)
                   .content("{\"ucionicaId\":1,\"red\":2,\"kolona\":3,\"potvrdi\":true}"))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.konzola.testId").value(5))
           .andExpect(jsonPath("$.potvrda.greska").value("Student još nije ušao u test."));
        verify(raspored).postavi(5L, 9L, new MestoCmd(1L, 2, 3, true, null));
    }

    /** Zastoj, isteklo čekanje i jedinstveni ključ iz {@code postavi} i {@code ukloni}: 409 sa porukom i vremenom. */
    @Test
    void greskeBazeSu409() throws Exception {
        List<RuntimeException> izuzeci = List.of(
                new CannotAcquireLockException("Lock wait timeout exceeded"),
                new DeadlockLoserDataAccessException("Deadlock found", null),
                new DuplicateKeyException("Duplicate entry"),
                new PessimisticLockException("zaključano"),
                new LockTimeoutException("isteklo"));
        for (RuntimeException e : izuzeci) {
            reset(raspored);
            when(raspored.postavi(eq(5L), eq(9L), any())).thenThrow(e);
            mvc.perform(put("/test/5/online/primerci/9/mesto").contentType(MediaType.APPLICATION_JSON).content(TELO))
               .andExpect(status().isConflict())
               .andExpect(jsonPath("$.reason").value(RasporedMesta.MESTO_SE_MENJA))
               .andExpect(jsonPath("$.time").isNotEmpty());
            when(raspored.ukloni(5L, 9L)).thenThrow(e);
            mvc.perform(delete("/test/5/online/primerci/9/mesto"))
               .andExpect(status().isConflict())
               .andExpect(jsonPath("$.reason").value("Mesto se upravo menja; pokušaj ponovo."))
               .andExpect(jsonPath("$.time").isNotEmpty());
        }
    }

    /** Ostale metode kontrolera se ne menjaju: zastoj iz {@code identitet} je i dalje 500; neočekivano iz {@code postavi} je 500. */
    @Test
    void ostaleGreskeGlobalnimPutem() throws Exception {
        when(service.identitet(eq(5L), eq(9L), any())).thenThrow(new CannotAcquireLockException("Lock wait timeout exceeded"));
        mvc.perform(post("/test/5/online/primerci/9/identitet").contentType(MediaType.APPLICATION_JSON)
                   .content("{\"potvrdjen\":true}"))
           .andExpect(status().isInternalServerError())
           .andExpect(jsonPath("$.reason").value("Sistemska greška."));

        when(raspored.postavi(eq(5L), eq(9L), any())).thenThrow(new IllegalStateException("neočekivano"));
        mvc.perform(put("/test/5/online/primerci/9/mesto").contentType(MediaType.APPLICATION_JSON).content(TELO))
           .andExpect(status().isInternalServerError())
           .andExpect(jsonPath("$.reason").value("Sistemska greška."));
    }
}
