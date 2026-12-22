package tri.novica.gfssystem.advice;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UploadExceptionHandlerTest {

    @ParameterizedTest
    @ValueSource(strings = {"/public/nalog/testovi/7/fajl", "/test/7/fajl/primerci/3/fajl", "/fajl-zadaci", "/fajl-zadaci/2/proba"})
    void prevelikFajlTestaJe413(String putanja) {
        assertEquals(413, status(putanja));
    }

    @Test
    void ostaliUploadiOstaju400() {
        assertEquals(400, status("/prezentacije/7/fajlovi"));
        assertEquals(400, status("/mediji"));
    }

    private static int status(String putanja) {
        return new UploadExceptionHandler().prevelikFajl(new MaxUploadSizeExceededException(1), new MockHttpServletRequest("POST", putanja))
                .getStatusCode().value();
    }
}
