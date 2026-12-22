package tri.novica.gfssystem.entity.ispit;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import tri.novica.gfssystem.entity.Grupa;
import tri.novica.gfssystem.entity.Predmet;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Zakazan ispit (V38, spec zakazivanja ispita 2 i 9): jedno polaganje predmeta i grupe. Stanje se ne čuva posebno: računa se
 * iz {@code najavljen}, {@code rasporedObjavljen}, {@code otkazan}, napravljenih testova i datuma ({@code IspitPravila.stanje}).
 * Nacrt ({@code najavljen == null}) student ne vidi. Grupa i predmet se ne menjaju posle najave.
 */
@Entity
@Table(name = "ispiti")
@Getter @Setter @NoArgsConstructor
public class Ispit {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "predmet_id", nullable = false)
    private Predmet predmet;
    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "grupa_id", nullable = false)
    private Grupa grupa;
    @Column(nullable = false, length = 80)
    private String naziv;
    private LocalDate datum;
    @Column(length = 80)
    private String mesto;
    @Column(length = 500)
    private String napomena;
    @Column(nullable = false)
    private boolean prijava;
    private LocalDateTime rokPrijave;
    private LocalDateTime najavljen;
    private LocalDateTime rasporedObjavljen;
    private LocalDateTime otkazan;
    @Column(nullable = false)
    private long seme;
    @Column(nullable = false)
    private LocalDateTime kreirano;
    @Column(nullable = false)
    private LocalDateTime izmenjeno;
}
