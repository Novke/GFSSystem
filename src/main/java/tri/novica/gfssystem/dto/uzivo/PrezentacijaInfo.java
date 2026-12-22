package tri.novica.gfssystem.dto.uzivo;

import tri.novica.gfssystem.dto.ispit.Oznaka;

import tri.novica.gfssystem.entity.uzivo.TelefonPrikaz;
import tri.novica.gfssystem.entity.uzivo.Tema;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Prezentacija u listi; {@code brojPitanja} je broj slajdova sa rundama (PITANJE i ZADATAK), {@code aktivnoIzvodjenjeId}
 * je izvođenje u toku ili {@code null}. {@code vezba} je redni broj vežbe ({@code null} = bez broja), {@code vrsta} se
 * računa iz slajdova, {@code brojZadataka} broji slajdove ZADATAK, {@code poslednjePustanje} je početak najnovijeg
 * izvođenja (bilo koje grupe) ili {@code null}, {@code brojFajlova} broji fajlove uz prezentaciju (i uz celu i uz slajdove).
 * {@code ispit} je naziv ispita za koji je prezentacija priprema ({@code null} = obična prezentacija sa časa), {@code ispitDatum}
 * njegov datum ili {@code null} (V31, {@code PATCH /prezentacije/{id}/ispit}). {@code ispitTipTesta} je tip testa pripreme
 * ({@code T14}, {@code null} = vidi se odmah), {@code ispitVidljiv} da li se priprema sada vidi studentima (bez tipa uvek).
 */
public record PrezentacijaInfo(Long id, String naziv, String opis, PredmetKratko predmet, long brojSlajdova,
                               long brojPitanja, LocalDateTime izmenjeno, boolean takmicenje,
                               TelefonPrikaz telefonPrikaz, boolean detaljiDozvoljeni, long brojIzvodjenja,
                               Long aktivnoIzvodjenjeId, Tema tema, Integer vezba, VrstaPrezentacije vrsta,
                               long brojZadataka, LocalDateTime kreirano, LocalDateTime poslednjePustanje,
                               long brojFajlova, String ispit, LocalDate ispitDatum,
                               Oznaka ispitTipTesta, boolean ispitVidljiv) {
}
