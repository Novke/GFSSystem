package tri.novica.gfssystem.service.fajltest;

import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import tri.novica.gfssystem.entity.fajltest.VrstaFajla;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.service.uzivo.MedijService;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;

/** Fajl u memoriji: otpremljen (ime je očišćeno) ili za preuzimanje. Najviše 10 MB, pa cela kopija u memoriji nije problem. */
public record FajlDokument(String naziv, byte[] sadrzaj) {

    public static final long MAX_VELICINA = 10L * 1024 * 1024;
    private static final byte[] PDF = "%PDF-".getBytes(StandardCharsets.US_ASCII);

    public static FajlDokument iz(MultipartFile fajl) {
        if (fajl == null) throw new SystemException(MedijService.PRAZAN_FAJL, HttpStatus.BAD_REQUEST);
        try {
            return iz(fajl.getOriginalFilename(), fajl.getBytes());
        } catch (IOException e) {
            throw new UncheckedIOException("Fajl nije pročitan.", e);
        }
    }

    static FajlDokument iz(String original, byte[] sadrzaj) {
        if (sadrzaj == null || sadrzaj.length == 0) throw new SystemException(MedijService.PRAZAN_FAJL, HttpStatus.BAD_REQUEST);
        String ime = original == null ? "" : original;
        return new FajlDokument(MedijService.nazivIzUploada(ime.substring(Math.max(ime.lastIndexOf('/'), ime.lastIndexOf('\\')) + 1)), sadrzaj);
    }

    public String sha256() {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(sadrzaj));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    boolean jePdf() {
        return sadrzaj.length > PDF.length && Arrays.equals(sadrzaj, 0, PDF.length, PDF, 0, PDF.length);
    }

    public MedijService.Fajl zaPreuzimanje() {
        String mime = jePdf() ? "application/pdf" : MedijService.MIME_DOCX;
        return new MedijService.Fajl(mime, sadrzaj.length, new ByteArrayResource(sadrzaj), null);
    }

    static String ekstenzija(VrstaFajla vrsta) {
        return "." + vrsta.name().toLowerCase(Locale.ROOT);
    }
}
