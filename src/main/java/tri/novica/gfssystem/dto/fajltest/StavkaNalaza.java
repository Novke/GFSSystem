package tri.novica.gfssystem.dto.fajltest;

import java.util.List;

/**
 * Jedna izmerena činjenica: {@code udeo} 0..1, {@code nadjeno} je rečenica za studenta, {@code primeri} počeci pasusa sa greškom.
 * {@code kljuc} je jedinstven u zahtevu; u zahtevu iz delova počinje rednim brojem dela ({@code 2.natpis}).
 */
public record StavkaNalaza(String kljuc, String naziv, double tezina, double udeo, String nadjeno, List<String> primeri) {}
