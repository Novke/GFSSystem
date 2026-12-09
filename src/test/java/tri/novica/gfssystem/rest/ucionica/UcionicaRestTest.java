package tri.novica.gfssystem.rest.ucionica;

import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PessimisticLockException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tri.novica.gfssystem.dto.ucionica.RacunarInfo;
import tri.novica.gfssystem.dto.ucionica.UcionicaCmd;
import tri.novica.gfssystem.dto.ucionica.UcionicaInfo;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.service.ucionica.UcionicaService;

import java.time.LocalDateTime;
import java.util.List;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Učionice (spec učionica 7.2): statusi (201 za pravljenje, 204 za brisanje), oblik odgovora i preslikavanje grešaka baze u 409
 * {@value UcionicaRest#ZAUZETO} samo u ovom kontroleru; ostale neočekivane greške idu globalnim putem (500).
 */
@WebMvcTest(UcionicaRest.class)
class UcionicaRestTest {

    static final UcionicaInfo GLAVNA = new UcionicaInfo(1L, "Glavna učionica", 5, 3, true, 2);
    static final String TELO = "{\"naziv\":\"Lab 2\",\"redovi\":4,\"kolone\":6}";

    @Autowired MockMvc mvc;
    @MockitoBean UcionicaService service;

    @Test
    void spisakIRacunari() throws Exception {
        when(service.spisak()).thenReturn(List.of(GLAVNA));
        mvc.perform(get("/ucionice"))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$[0].id").value(1))
           .andExpect(jsonPath("$[0].naziv").value("Glavna učionica"))
           .andExpect(jsonPath("$[0].redovi").value(5))
           .andExpect(jsonPath("$[0].kolone").value(3))
           .andExpect(jsonPath("$[0].glavna").value(true))
           .andExpect(jsonPath("$[0].racunara").value(2));

        when(service.racunari(1L)).thenReturn(List.of(new RacunarInfo(7L, 2, 3, null,
                LocalDateTime.of(2026, 12, 9, 10, 12, 4, 123_000_000), LocalDateTime.of(2026, 12, 10, 8, 0))));
        mvc.perform(get("/ucionice/1/racunari"))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$[0].id").value(7))
           .andExpect(jsonPath("$[0].red").value(2))
           .andExpect(jsonPath("$[0].kolona").value(3))
           .andExpect(jsonPath("$[0].opis").value(nullValue()))
           .andExpect(jsonPath("$[0].naucio").value("2026-12-09T10:12:04.123"))
           .andExpect(jsonPath("$[0].poslednjiPut").value("2026-12-10T08:00:00"));
    }

    @Test
    void pravljenjeIzmenaBrisanje() throws Exception {
        UcionicaInfo nova = new UcionicaInfo(4L, "Lab 2", 4, 6, false, 0);
        when(service.napravi(new UcionicaCmd("Lab 2", 4, 6))).thenReturn(nova);
        mvc.perform(post("/ucionice").contentType(MediaType.APPLICATION_JSON).content(TELO))
           .andExpect(status().isCreated())
           .andExpect(jsonPath("$.id").value(4))
           .andExpect(jsonPath("$.glavna").value(false));

        when(service.izmeni(4L, new UcionicaCmd("Lab 2", 4, 6))).thenReturn(nova);
        mvc.perform(put("/ucionice/4").contentType(MediaType.APPLICATION_JSON).content(TELO))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.naziv").value("Lab 2"));

        mvc.perform(delete("/ucionice/4")).andExpect(status().isNoContent()).andExpect(content().string(""));
        verify(service).obrisi(4L);
        mvc.perform(delete("/ucionice/4/racunari/9")).andExpect(status().isNoContent()).andExpect(content().string(""));
        verify(service).zaboravi(4L, 9L);
    }

    /** Zastoj, isteklo čekanje i jedinstveni ključ iz servisa: 409 sa porukom i vremenom (telo kao globalni rukovalac). */
    @Test
    void greskeBazeSu409() throws Exception {
        List<RuntimeException> izuzeci = List.of(
                new CannotAcquireLockException("Lock wait timeout exceeded"),
                new DeadlockLoserDataAccessException("Deadlock found", null),
                new DuplicateKeyException("Duplicate entry"),
                new PessimisticLockException("zaključano"),
                new LockTimeoutException("isteklo"));
        for (RuntimeException e : izuzeci) {
            reset(service);
            when(service.izmeni(eq(4L), any())).thenThrow(e);
            mvc.perform(put("/ucionice/4").contentType(MediaType.APPLICATION_JSON).content(TELO))
               .andExpect(status().isConflict())
               .andExpect(jsonPath("$.reason").value(UcionicaRest.ZAUZETO))
               .andExpect(jsonPath("$.time").isNotEmpty());
            doThrow(e).when(service).obrisi(4L);
            mvc.perform(delete("/ucionice/4"))
               .andExpect(status().isConflict())
               .andExpect(jsonPath("$.reason").value("Učionica se upravo menja; pokušaj ponovo."));
        }
    }

    @Test
    void ostaleGreske() throws Exception {
        when(service.napravi(any())).thenThrow(new IllegalStateException("neočekivano"));
        mvc.perform(post("/ucionice").contentType(MediaType.APPLICATION_JSON).content(TELO))
           .andExpect(status().isInternalServerError())
           .andExpect(jsonPath("$.reason").value("Sistemska greška."));

        doThrow(new SystemException("Računar ne postoji.", HttpStatus.NOT_FOUND)).when(service).zaboravi(1L, 2L);
        mvc.perform(delete("/ucionice/1/racunari/2"))
           .andExpect(status().isNotFound())
           .andExpect(jsonPath("$.reason").value("Računar ne postoji."));

        when(service.izmeni(eq(1L), any())).thenThrow(new SystemException("Učionica „X“ već postoji.", HttpStatus.CONFLICT));
        mvc.perform(put("/ucionice/1").contentType(MediaType.APPLICATION_JSON).content(TELO))
           .andExpect(status().isConflict())
           .andExpect(jsonPath("$.reason").value("Učionica „X“ već postoji."));
    }
}
