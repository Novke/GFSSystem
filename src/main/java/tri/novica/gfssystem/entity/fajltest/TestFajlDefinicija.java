package tri.novica.gfssystem.entity.fajltest;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/** Prepis zadatka na jednom testu (spec 3.2). Uputstvo, izdavanje fajla i pregled čitaju samo ovo, nikad {@link FajlZadatak}. */
@Entity
@Table(name = "test_fajl_definicije")
@Getter @Setter @NoArgsConstructor
public class TestFajlDefinicija {
    @Id
    @Column(name = "test_id")
    private Long testId;
    @Column(nullable = false, length = 200)
    private String naziv;
    @Column(nullable = false, columnDefinition = "mediumtext")
    private String uputstvo;
    @Column(nullable = false, columnDefinition = "mediumtext")
    private String zahtevi;
    @Column(nullable = false, columnDefinition = "mediumtext")
    private String sidra;
    @Column(name = "trazi_pdf", nullable = false)
    private boolean traziPdf;
    @Column(nullable = false, length = 200)
    private String pocetniNaziv;
    @Column(nullable = false, length = 300)
    private String pocetniPutanja;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(name = "pocetni_sha256", nullable = false, length = 64)
    private String pocetniSha256;
    @Column(nullable = false)
    private long pocetniVelicina;
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR) @Column(nullable = false, length = 20)
    private BezPecata bezPecata = BezPecata.PRIMI_SA_OZNAKOM;
    /** Kad su pravila poslednji put prepisana iz zadatka. */
    @Column(nullable = false)
    private LocalDateTime prepisano;

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        return o instanceof TestFajlDefinicija that && testId != null && testId.equals(that.getTestId());
    }

    @Override
    public int hashCode() {
        return TestFajlDefinicija.class.hashCode();
    }
}
