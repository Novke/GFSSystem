package tri.novica.gfssystem.dto.fajltest;

/** Naslov koji rad mora da ima; {@code broj == null} = naslov bez broja (Literatura). */
public record SidroNaslova(String tekst, Integer nivo, String broj) {}
