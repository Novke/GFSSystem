package tri.novica.gfssystem.dto.test.online;

/** Potvrda ili povlačenje potvrde identiteta (spec 24.3); napomena je obavezna za potvrdu posle zatvaranja smene. */
public record IdentitetCmd(Boolean potvrdjen, String napomena) {
}
