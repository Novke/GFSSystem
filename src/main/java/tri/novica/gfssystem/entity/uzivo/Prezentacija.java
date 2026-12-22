package tri.novica.gfssystem.entity.uzivo;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tri.novica.gfssystem.entity.Predmet;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Prezentacija predmeta. Slajdovi nisu kolekcija ovde, čitaju se preko {@code SlajdRepository} po {@code rb}. */
@Entity
@Table(name = "prezentacije")
@Getter @Setter @NoArgsConstructor
public class Prezentacija {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(optional = false)
    private Predmet predmet;
    @Column(nullable = false, length = 200)
    private String naziv;
    @Column(length = 1000)
    private String opis;
    @Column(nullable = false)
    private boolean takmicenje;
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR) @Column(nullable = false, length = 20)
    private TelefonPrikaz telefonPrikaz;
    @Column(nullable = false)
    private boolean detaljiDozvoljeni;
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR) @Column(nullable = false, length = 20)
    private Tema tema = Tema.NACRT;
    /** Klodova serija upisa (MCP); null za prezentacije napravljene u UI-ju. */
    @Column(length = 60)
    private String serija;
    /** Redni broj vežbe (0-99, V21): redosled liste, grupisanje i predlog sledeće; {@code null} = bez broja. */
    @Column
    private Integer vezba;
    /**
     * Naziv ispita za koji je prezentacija priprema (V31, do 80 znakova, npr. "1. kolokvijum"); {@code null} = obična
     * prezentacija sa časa. Fajlovi pripreme se na nalogu vide svim studentima predmeta ({@code PristupFajlovima}).
     */
    @Column(length = 80)
    private String ispit;
    /** Datum ispita (V31), nije obavezan; postoji samo uz {@link #ispit}. */
    @Column
    private LocalDate ispitDatum;
    /**
     * Tip testa pripreme (V38, T14, samo uz {@link #ispit}): sa njim se priprema studentu vidi tek kad postoji najavljen,
     * neotkazan ispit njegove grupe sa testom tog tipa ({@code PristupFajlovima}); {@code null} = vidi se odmah, kao pre V38.
     */
    @Column(name = "ispit_tip_testa_id")
    private Long ispitTipTestaId;
    @Column(nullable = false)
    private LocalDateTime kreirano;
    @Column(nullable = false)
    private LocalDateTime izmenjeno;

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        return o instanceof Prezentacija that && id != null && id.equals(that.getId());
    }

    @Override
    public int hashCode() {
        return Prezentacija.class.hashCode();
    }
}
