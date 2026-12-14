package tri.novica.gfssystem.entity.portal;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tri.novica.gfssystem.entity.ucenje.RazlogIzvlacenja;

import java.time.LocalDateTime;

/**
 * Jedan izvučen zadatak pri vežbanju (spec studentskog dela 5.4, 5.7): student, varijanta i njen list ({@code temaId},
 * {@code null} kad je list obrisan). Provera i rešenje idu preko id-ja ovog reda, uvek uz id studenta iz sesije. Bez
 * bodova i aktivnosti; brisanje varijante briše i red (FK {@code ON DELETE CASCADE}).
 */
@Entity
@Table(name = "vezbanja")
@Getter @Setter @NoArgsConstructor
public class Vezbanje {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "student_id", nullable = false)
    private Long studentId;
    @Column(name = "varijanta_id", nullable = false)
    private Long varijantaId;
    @Column(name = "grupa_zadataka_id")
    private Long temaId;
    @Column(nullable = false)
    private LocalDateTime izvuceno;
    private Boolean prvaProveraTacno;
    @Column(nullable = false)
    private int brojProvera;
    private Boolean tacno;
    @Column(nullable = false)
    private boolean resenjePrikazano;

    // Podaci o učenju (V34, spec podataka o učenju 4.3): sve kolone mogu biti prazne, stari redovi ostaju kakvi jesu.
    /** Nivo varijante (1-3) u trenutku izvlačenja; nivo varijante se kasnije može promeniti. Kolona je tinyint. */
    @JdbcTypeCode(SqlTypes.TINYINT)
    private Integer nivo;
    /** Zašto je zadatak izvučen; {@code null} za stare redove. */
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(length = 10)
    private RazlogIzvlacenja razlog;
    /** Prva provera; vreme rada na zadatku = {@code prvaProvera - izvuceno}. */
    private LocalDateTime prvaProvera;
    private LocalDateTime poslednjaProvera;
    /** Kada je prvi put otvorio rešenje ("rešenje pre pokušaja" = bez {@code prvaProvera} ili pre nje). */
    private LocalDateTime resenjeVreme;
    /** Šta je uneo pri prvoj proveri, po poljima (JSON), najviše 2 000 znakova (duže se odseca pri upisu). */
    @Column(length = 2000)
    private String prvoUneto;
}
