package tri.novica.gfssystem.dto.ispit;

/**
 * Smena ispita: {@code pocetak} {@code "HH:mm"}, kapacitet ({@code null} = neograničeno), broj studenata u njoj, mesto
 * ({@code null} = mesto ispita).
 */
public record IspitSmenaInfo(Long id, int rb, String pocetak, Integer kapacitet, long brojStudenata, String mesto) {
}
