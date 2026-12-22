package tri.novica.gfssystem.dto.fajltest;

/** Naslov koji rad mora da ima. {@code broj == null} = naslov bez broja (Literatura); sama vrednost broja se ne poredi. */
public record SidroNaslova(String tekst, Integer nivo, String broj) {}
