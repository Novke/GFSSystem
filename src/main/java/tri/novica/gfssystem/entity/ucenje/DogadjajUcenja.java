package tri.novica.gfssystem.entity.ucenje;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * Jedan događaj u dnevniku učenja ({@code dogadjaji_ucenja}, spec podataka o učenju 4.1): ko je kad šta otvorio u nalogu.
 * {@code vreme} je {@code datetime(3)} iz {@code Clock} bean-a; {@code predmetId} je samo radi lakše analize (bez FK),
 * {@code objekatId} zavisi od vrste ({@link VrstaDogadjaja}), {@code detalj} je kratka oznaka (nikad slobodan tekst).
 * Nikad ne nosi ime, indeks, IP ni User-Agent; brisanje studenta briše i njegove događaje (FK {@code ON DELETE CASCADE}).
 * Id-jevi bez veza, jer se red samo upisuje i čita kroz upite.
 */
@Entity
@Table(name = "dogadjaji_ucenja")
@Getter @Setter @NoArgsConstructor
public class DogadjajUcenja {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "student_id", nullable = false)
    private Long studentId;
    @Column(nullable = false)
    private LocalDateTime vreme;
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 30)
    private VrstaDogadjaja vrsta;
    @Column(name = "predmet_id")
    private Long predmetId;
    @Column(name = "objekat_id")
    private Long objekatId;
    @Column(length = 40)
    private String detalj;
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(length = 12)
    private UredjajUcenja uredjaj;
}
