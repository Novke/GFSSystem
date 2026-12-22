package tri.novica.gfssystem.dto.ispit;

/** Student koji sme na ispit, a nije na spisku. */
public record KandidatIspita(Long studentId, String ime, String prezime, String indeks, Integer godina) {
}
