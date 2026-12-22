package tri.novica.gfssystem.dto.ispit;

import tri.novica.gfssystem.entity.ispit.StanjeZahteva;

import java.time.LocalDateTime;

/**
 * Zahtev za ulaz van smene za nastavnika: {@code smenaStudenta} = vreme smene u kojoj je student bio raspoređen kad je zahtev
 * nastao ({@code null}: nije bio na spisku ili bez smene), {@code trenutnaSmena} = vreme smene u koju traži ulaz.
 */
public record ZahtevUlaza(Long id, Long ispitId, String ispitNaziv, Long studentId, String ime, String prezime, String indeks,
                          boolean naSpisku, String smenaStudenta, Long trenutnaSmenaId, String trenutnaSmena,
                          StanjeZahteva stanje, LocalDateTime kreirano, LocalDateTime resen) {
}
