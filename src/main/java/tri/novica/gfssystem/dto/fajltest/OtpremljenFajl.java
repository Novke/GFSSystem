package tri.novica.gfssystem.dto.fajltest;

import java.time.LocalDateTime;

/** Potvrda privremenog otpremanja fajla zadatka: id važi jednom i najduže do {@code vaziDo}. */
public record OtpremljenFajl(String id, LocalDateTime vaziDo) {}
