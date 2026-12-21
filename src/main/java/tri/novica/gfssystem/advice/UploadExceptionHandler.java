package tri.novica.gfssystem.advice;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

import java.time.LocalDateTime;
import java.util.regex.Pattern;

/**
 * Greške uploada (multipart) kao 400 sa porukom za korisnika, u istom obliku kao {@link ApiExceptionHandler}.
 * Mora imati prednost: {@code ApiExceptionHandler} hvata svaki {@code Exception}, a od više advice-a pobeđuje prvi
 * po redosledu koji ima odgovarajući handler, ne najspecifičniji.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
public class UploadExceptionHandler {

    private static final Pattern TEST_SA_FAJLOM = Pattern.compile("/fajl-zadaci|/test(ovi)?/\\d+/fajl");

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ApiException> prevelikFajl(MaxUploadSizeExceededException ex, HttpServletRequest zahtev) {
        log.info("Upload odbijen: prevelik fajl");
        if (TEST_SA_FAJLOM.matcher(zahtev.getRequestURI()).find()) {
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(new ApiException("Fajl je veći od 10 MB.", LocalDateTime.now()));
        }
        return ResponseEntity.badRequest().body(new ApiException("Slika je veća od 10 MB.", LocalDateTime.now()));
    }

    @ExceptionHandler(MultipartException.class)
    ResponseEntity<ApiException> neispravanUpload(MultipartException ex) {
        log.info("Upload odbijen: {}", ex.getClass().getSimpleName());
        return ResponseEntity.badRequest().body(new ApiException("Neispravan upload.", LocalDateTime.now()));
    }
}
