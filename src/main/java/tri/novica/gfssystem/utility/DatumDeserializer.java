package tri.novica.gfssystem.utility;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/**
 * {@code LocalDate} koji prihvata samo JSON string {@code YYYY-MM-DD} (strogo ISO, {@code 2026-02-30} je greška).
 * Podrazumevani deserijalizator broj čita kao dan od 1970. i prihvata niz {@code [2026,12,9]}; ovde su to greške (400
 * {@code Neispravan format podataka.} preko {@code ApiExceptionHandler}). Za {@code null} se ne poziva, pa ostaje
 * {@code null}. Uključuje se samo na polju ili parametru: {@code @JsonDeserialize(using = DatumDeserializer.class)}.
 */
public class DatumDeserializer extends ValueDeserializer<LocalDate> {

    @Override
    public LocalDate deserialize(JsonParser p, DeserializationContext ctxt) {
        if (p.currentToken() != JsonToken.VALUE_STRING) {
            return (LocalDate) ctxt.handleUnexpectedToken(LocalDate.class, p);
        }
        String tekst = p.getString();
        try {
            return LocalDate.parse(tekst);
        } catch (DateTimeParseException e) {
            return (LocalDate) ctxt.handleWeirdStringValue(LocalDate.class, tekst, "nije datum YYYY-MM-DD");
        }
    }
}
