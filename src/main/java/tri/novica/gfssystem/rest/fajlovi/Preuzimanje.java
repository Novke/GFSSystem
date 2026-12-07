package tri.novica.gfssystem.rest.fajlovi;

import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import tri.novica.gfssystem.entity.fajlovi.FajlPrezentacije;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.service.uzivo.MedijService;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;

/**
 * Odgovori za fajl uz prezentaciju; jedino mesto njihovih zaglavlja. Pravila "ko sme" su u {@code PristupFajlovima}, ovde ih nema.
 * <ul>
 * <li>{@link #odgovor}: preuzimanje, jedno za sva tri puta (nastavnik, čas po kodu, nalog; spec fajlova 5.1) i sve vrste, i HTML:
 * {@code Content-Type} iz baze, {@code attachment} sa {@code filename} (ASCII zamena) i {@code filename*=UTF-8''...},
 * {@code nosniff}, {@code CSP sandbox}, {@code no-store}, {@code Content-Length}.</li>
 * <li>{@link #prikaz}: HTML materijal otvoren u pregledaču (spec HTML materijala, odluka 4; nalog studenta i nastavnik), samo za
 * HTML (ostalo 404 {@code Nije pronađeno.}). {@code inline}, ali u peskovniku: {@code sandbox allow-scripts} bez
 * {@code allow-same-origin} daje dokumentu neprozirno poreklo i kad se otvori sam u kartici (bez kolačića, {@code localStorage}
 * i pristupa stranici oko sebe; zahtev ka {@code /api/*} ne nosi kolačiće naloga, a {@code ProveraPoreklaFilter} odbija upis sa
 * {@code Origin: null}), a {@code default-src 'none'} i {@code form-action 'none'} zabranjuju svaki spoljni resurs, mrežni
 * zahtev i slanje forme. Materijal sme samo ugrađen CSS, ugrađen JS i {@code data:} slike, fontove i zvuk. Zaštitu daje
 * zaglavlje, ne poverenje u autora fajla. {@code frame-ancestors 'self'} (dodatak spec-u): materijal sme da uokviri samo
 * stranica GFS-a, a pregledač tada ne primenjuje {@code X-Frame-Options: SAMEORIGIN} hosta (nginx), koje bi po HTML
 * standardu poredio sa neprozirnim poreklom peskovnika i odbio okvir.</li>
 * </ul>
 */
public final class Preuzimanje {

    /** CSP prikaza HTML materijala (spec HTML materijala, odluka 4, plus {@code frame-ancestors 'self'}); menja se samo zajedno sa spec-om. */
    public static final String CSP_PRIKAZA = "sandbox allow-scripts; default-src 'none'; script-src 'unsafe-inline'; "
            + "style-src 'unsafe-inline'; img-src data:; font-src data:; media-src data:; base-uri 'none'; form-action 'none'; "
            + "frame-ancestors 'self'";
    static final String NIJE_PRONADJENO = "Nije pronađeno.";

    private Preuzimanje() {
    }

    public static ResponseEntity<Resource> odgovor(FajlPrezentacije f, MedijService.Fajl fajl) {
        return odgovor(f.getNaziv(), fajl);
    }

    public static ResponseEntity<Resource> odgovor(String naziv, MedijService.Fajl fajl) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(fajl.mime()))
                .contentLength(fajl.velicina())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition(naziv))
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "sandbox")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(fajl.sadrzaj());
    }

    /**
     * HTML materijal za prikaz u pregledaču (okvir na nalogu, nova kartica kod nastavnika); 404 {@code Nije pronađeno.} za svaku
     * drugu vrstu ({@link MedijService#jeHtml}: medij {@code FAJL_PREZENTACIJE} sa MIME-om HTML-a, proveren pri otpremanju).
     * {@code Content-Type} je stalan, ne iz baze.
     */
    public static ResponseEntity<Resource> prikaz(String naziv, MedijService.Fajl fajl) {
        if (!MedijService.jeHtml(fajl)) {
            throw new SystemException(NIJE_PRONADJENO, HttpStatus.NOT_FOUND);
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(MedijService.MIME_HTML))
                .contentLength(fajl.velicina())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition("inline", naziv))
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", CSP_PRIKAZA)
                .header("Referrer-Policy", "no-referrer")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(fajl.sadrzaj());
    }

    /** {@code attachment; filename="ascii"; filename*=UTF-8''procenat-kodirano}. */
    static String disposition(String naziv) {
        return disposition("attachment", naziv);
    }

    /** {@code <tip>; filename="ascii"; filename*=UTF-8''procenat-kodirano} ({@code attachment} ili {@code inline}). */
    static String disposition(String tip, String naziv) {
        return tip + "; filename=\"" + asciiZamena(naziv) + "\"; filename*=UTF-8''" + rfc5987(naziv);
    }

    /** Slova bez dijakritika (č -> c, đ -> dj), ostalo van ASCII-ja i navodnici postaju {@code _}. */
    static String asciiZamena(String naziv) {
        String s = naziv.replace("đ", "dj").replace("Đ", "Dj");
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            sb.append(c >= 0x20 && c < 0x7F && c != '"' && c != '\\' ? c : '_');
        }
        return sb.toString();
    }

    /** RFC 5987: sve osim {@code attr-char} se kodira kao UTF-8 bajtovi. */
    static String rfc5987(String naziv) {
        StringBuilder sb = new StringBuilder();
        for (byte b : naziv.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xFF;
            boolean attr = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || "!#$&+-.^_`|~".indexOf(c) >= 0;
            if (attr) sb.append((char) c);
            else sb.append('%').append(String.format("%02X", c));
        }
        return sb.toString();
    }
}
