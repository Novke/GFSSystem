package tri.novica.gfssystem.entity.fajltest;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/** Jedno otpremanje; ništa se ne briše, važi poslednji {@code DOCX} primerka. Fajl je lični podatak studenta. */
@Entity
@Table(name = "test_predati_fajlovi")
@Getter @Setter @NoArgsConstructor
public class PredatiFajl {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "primerak_id", nullable = false)
    private Long primerakId;
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR) @Column(nullable = false, length = 10)
    private VrstaFajla vrsta;
    @Column(nullable = false, length = 200)
    private String naziv;
    @Column(nullable = false)
    private long velicina;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(nullable = false, length = 64)
    private String sha256;
    @Column(nullable = false, length = 300)
    private String putanja;
    @Column(nullable = false)
    private LocalDateTime otpremljen;
    /** {@code File.lastModified} iz pregledača, samo za prikaz. */
    private LocalDateTime izmenjenKodStudenta;
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR) @Column(nullable = false, length = 10)
    private Otpremio otpremio;
    /** Samo za {@code DOCX}. */
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR) @Column(length = 12)
    private PecatStanje pecatStanje;
    /** Tuđi pečati nađeni u fajlu, zarezom; čiji su, razrešava se pri čitanju. */
    @Column(length = 500)
    private String pecatTudji;

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        return o instanceof PredatiFajl that && id != null && id.equals(that.getId());
    }

    @Override
    public int hashCode() {
        return PredatiFajl.class.hashCode();
    }
}
