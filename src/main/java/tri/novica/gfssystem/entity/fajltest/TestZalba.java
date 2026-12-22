package tri.novica.gfssystem.entity.fajltest;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/** Žalba studenta na jedan zahtev (najviše jedna) i odgovor nastavnika. */
@Entity
@Table(name = "test_zalbe")
@Getter @Setter @NoArgsConstructor
public class TestZalba {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "primerak_zahtev_id", nullable = false)
    private Long primerakZahtevId;
    @Column(nullable = false, length = 1000)
    private String tekst;
    @Column(nullable = false)
    private LocalDateTime podneta;
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR) @Column(nullable = false, length = 12)
    private StanjeZalbe stanje;
    @Column(length = 1000)
    private String odgovor;
    private LocalDateTime resena;
    private Double poeniPre;
    private Double poeniPosle;

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        return o instanceof TestZalba that && id != null && id.equals(that.getId());
    }

    @Override
    public int hashCode() {
        return TestZalba.class.hashCode();
    }
}
