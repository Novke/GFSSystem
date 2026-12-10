package tri.novica.gfssystem.entity.ucenje;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Stanje materijala jednog predmeta u jednoj nedelji ({@code stanje_materijala}, spec podataka o učenju 4.4), za pitanje "kako
 * sam ja napredovao" uz materijal koji je tada postojao: jedan red po (predmet, nedelja), {@code nedelja} = ponedeljak.
 * Brojevi: prezentacije, njihovi slajdovi, pripreme za ispit, fajlovi, AKTIVNE varijante PREDAVANJE banke, tipovi otvoreni
 * za vežbanje, izvođenja i predavanja u tekućoj školskoj godini. {@code upisano} je kad je posao upisao ili poslednji put
 * osvežio red (iz {@code Clock}-a), pa se nadoknađen red (npr. četvrtak posle starta) razlikuje od ponedeljka u 4:30. Bez
 * studenata i ličnih podataka; brisanje predmeta briše i njegove redove (FK {@code ON DELETE CASCADE}).
 */
@Entity
@Table(name = "stanje_materijala")
@Getter @Setter @NoArgsConstructor
public class StanjeMaterijala {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "predmet_id", nullable = false)
    private Long predmetId;
    @Column(nullable = false)
    private LocalDate nedelja;
    @Column(nullable = false)
    private int prezentacija;
    @Column(nullable = false)
    private int slajdova;
    @Column(nullable = false)
    private int priprema;
    @Column(nullable = false)
    private int fajlova;
    @Column(nullable = false)
    private int aktivnihVarijanti;
    @Column(nullable = false)
    private int otvorenihTipova;
    @Column(nullable = false)
    private int izvodjenja;
    @Column(nullable = false)
    private int predavanja;
    @Column(nullable = false)
    private LocalDateTime upisano;
}
