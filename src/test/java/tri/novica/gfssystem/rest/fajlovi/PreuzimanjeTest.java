package tri.novica.gfssystem.rest.fajlovi;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.core.io.Resource;
import tri.novica.gfssystem.entity.uzivo.VrstaMedija;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.service.uzivo.MedijService;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class PreuzimanjeTest {

    static final byte[] HTML = "<!doctype html><title>x</title>".getBytes(StandardCharsets.UTF_8);
    /** Spec HTML materijala, odluka 4, doslovno, plus {@code frame-ancestors 'self'} (vidi {@code Preuzimanje}). */
    static final String CSP = "sandbox allow-scripts; default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; "
            + "img-src data:; font-src data:; media-src data:; base-uri 'none'; form-action 'none'; "
            + "frame-ancestors 'self'";

    static MedijService.Fajl html() {
        return new MedijService.Fajl(MedijService.MIME_HTML, HTML.length, new ByteArrayResource(HTML), VrstaMedija.FAJL_PREZENTACIJE);
    }

    static final byte[] PK = {0x50, 0x4B, 3, 4, 1, 2, 3};

    ResponseEntity<Resource> odgovor(String naziv) {
        return Preuzimanje.odgovor(naziv, new MedijService.Fajl("application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                PK.length, new ByteArrayResource(PK), VrstaMedija.FAJL_PREZENTACIJE));
    }

    @Test
    void zaglavljaPreuzimanja() {
        HttpHeaders h = odgovor("plan.docx").getHeaders();
        assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", h.getContentType().toString());
        assertEquals("nosniff", h.getFirst("X-Content-Type-Options"));
        assertEquals("sandbox", h.getFirst("Content-Security-Policy"));
        assertEquals("no-store", h.getFirst(HttpHeaders.CACHE_CONTROL));
        assertEquals(PK.length, h.getContentLength());
        assertTrue(h.getFirst(HttpHeaders.CONTENT_DISPOSITION).startsWith("attachment;"));
    }

    @Test
    void imeSaDijakriticimaIRazmakomJeUtf8() {
        String disp = odgovor("Vežbe čćžšđ 7.docx").getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
        assertTrue(disp.contains("filename=\"Vezbe cczsdj 7.docx\""), disp);
        assertTrue(disp.contains("filename*=UTF-8''Ve%C5%BEbe%20%C4%8D%C4%87%C5%BE%C5%A1%C4%91%207.docx"), disp);
        // Spring ga čita nazad kao isto ime
        assertEquals("Vežbe čćžšđ 7.docx", ContentDisposition.parse(disp).getFilename());
    }

    @Test
    void navodniciIKontrolniZnakoviNeLomeZaglavlje() {
        String disp = odgovor("a\"b.docx").getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
        assertTrue(disp.contains("filename=\"a_b.docx\""), disp);
        assertTrue(disp.contains("filename*=UTF-8''a%22b.docx"), disp);
    }

    @Test
    void preuzimanjeHtmlaJeIDaljeAttachmentUPeskovniku() {
        HttpHeaders h = Preuzimanje.odgovor("Kako se radi.html", html()).getHeaders();
        assertTrue(h.getFirst(HttpHeaders.CONTENT_DISPOSITION).startsWith("attachment;"));
        assertEquals("sandbox", h.getFirst("Content-Security-Policy"));
        assertEquals("nosniff", h.getFirst("X-Content-Type-Options"));
    }

    @Test
    void zaglavljaPrikazaTacnoKaoUSpecu() {
        ResponseEntity<Resource> r = Preuzimanje.prikaz("Kako se radi – Vežbe 7.html", html());
        HttpHeaders h = r.getHeaders();
        assertEquals(200, r.getStatusCode().value());
        assertEquals(MediaType.parseMediaType("text/html; charset=utf-8"), h.getContentType());
        assertEquals("inline; filename=\"Kako se radi _ Vezbe 7.html\"; filename*=UTF-8''Kako%20se%20radi%20%E2%80%93%20Ve%C5%BEbe%207.html",
                h.getFirst(HttpHeaders.CONTENT_DISPOSITION));
        assertEquals("nosniff", h.getFirst("X-Content-Type-Options"));
        assertEquals(CSP, h.getFirst("Content-Security-Policy"));
        assertEquals(Preuzimanje.CSP_PRIKAZA, CSP);
        assertEquals("no-referrer", h.getFirst("Referrer-Policy"));
        assertEquals("private, no-store", h.getFirst(HttpHeaders.CACHE_CONTROL));
        assertEquals(HTML.length, h.getContentLength());
        // tačno jedna vrednost svakog bezbednosnog zaglavlja (drugi CSP bi se primenio zajedno sa prvim)
        for (String ime : new String[]{"Content-Security-Policy", "X-Content-Type-Options", "Referrer-Policy", HttpHeaders.CACHE_CONTROL,
                HttpHeaders.CONTENT_DISPOSITION, HttpHeaders.CONTENT_TYPE}) {
            assertEquals(1, h.get(ime).size(), ime);
        }
        // CSP: peskovnik bez allow-same-origin (neprozirno poreklo) i ništa sa mreže
        assertFalse(CSP.contains("allow-same-origin"));
        assertFalse(CSP.contains("allow-forms") || CSP.contains("allow-popups") || CSP.contains("allow-top-navigation"));
    }

    @Test
    void prikazDrugeVrsteJe404() {
        for (MedijService.Fajl f : new MedijService.Fajl[]{
                new MedijService.Fajl("application/vnd.openxmlformats-officedocument.wordprocessingml.document", PK.length,
                        new ByteArrayResource(PK), VrstaMedija.FAJL_PREZENTACIJE),
                new MedijService.Fajl("application/pdf", 3, new ByteArrayResource(new byte[3]), VrstaMedija.FAJL_PREZENTACIJE),
                // HTML MIME na drugoj vrsti medija (ne postoji danas): nije materijal, fail-closed
                new MedijService.Fajl(MedijService.MIME_HTML, HTML.length, new ByteArrayResource(HTML), VrstaMedija.SLIKA)}) {
            SystemException ex = assertThrows(SystemException.class, () -> Preuzimanje.prikaz("x.html", f));
            assertEquals(404, ex.getCode());
            assertEquals("Nije pronađeno.", ex.getMessage());
        }
    }
}
