package tri.novica.gfssystem.entity.prijava;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * Poziv iz mejla dobrodošlice (V36): jednokratan link koji prijavi uređaj studenta kao kod sa mejla. U bazi je samo
 * SHA-256 (hex) tokena; rok 7 dana; {@code iskoriscen} ili {@code ponisten} != null = više ne važi. Student je samo id
 * (brisanje studenta briše pozive u bazi, CASCADE).
 */
@Entity
@Table(name = "pozivi_studenata")
@Getter @Setter @NoArgsConstructor
@DynamicUpdate
public class PozivStudenta {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "student_id", nullable = false)
    private Long studentId;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(nullable = false, length = 64, unique = true)
    private String tokenHes;
    @Column(nullable = false)
    private LocalDateTime kreiran;
    @Column(nullable = false)
    private LocalDateTime istice;
    private LocalDateTime iskoriscen;
    private LocalDateTime ponisten;

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        return o instanceof PozivStudenta that && id != null && id.equals(that.getId());
    }

    @Override
    public int hashCode() {
        return PozivStudenta.class.hashCode();
    }
}
