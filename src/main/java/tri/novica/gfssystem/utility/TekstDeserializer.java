package tri.novica.gfssystem.utility;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/**
 * {@code String} koji prihvata samo JSON string. Podrazumevani deserijalizator broj ili boolean tiho pretvara u tekst
 * ({@code 5} postaje {@code "5"}); ovde je to greška (400 {@code Neispravan format podataka.}). Za {@code null} se ne
 * poziva, pa ostaje {@code null}. Uključuje se samo na polju ili parametru:
 * {@code @JsonDeserialize(using = TekstDeserializer.class)}.
 */
public class TekstDeserializer extends ValueDeserializer<String> {

    @Override
    public String deserialize(JsonParser p, DeserializationContext ctxt) {
        if (p.currentToken() != JsonToken.VALUE_STRING) {
            return (String) ctxt.handleUnexpectedToken(String.class, p);
        }
        return p.getString();
    }
}
