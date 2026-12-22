package tri.novica.gfssystem.entity.fajltest;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * Zadatak testa sa fajlom: uputstvo, zahtevi i sidra (JSON, čita ih {@code DefinicijaJson}) i početni {@code .docx}
 * ({@code pocetniPutanja} relativno od {@code gfs.mediji.dir}). Zadatak je predložak: test pri
 * pravljenju dobija svoj prepis ({@link TestFajlDefinicija}).
 */
@Entity
@Table(name = "fajl_zadaci")
@Getter @Setter @NoArgsConstructor
public class FajlZadatak {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "predmet_id", nullable = false)
    private Long predmetId;
    @Column(nullable = false, length = 200)
    private String naziv;
    @Column(nullable = false, columnDefinition = "mediumtext")
    private String uputstvo;
    @Column(nullable = false, columnDefinition = "mediumtext")
    private String zahtevi;
    @Column(nullable = false, columnDefinition = "mediumtext")
    private String sidra;
    @Column(nullable = false)
    private int trajanjeMin;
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
    @Column(nullable = false)
    private boolean arhiviran;
    @Column(nullable = false)
    private LocalDateTime napravljen;
    @Column(nullable = false)
    private LocalDateTime izmenjen;

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        return o instanceof FajlZadatak that && id != null && id.equals(that.getId());
    }

    @Override
    public int hashCode() {
        return FajlZadatak.class.hashCode();
    }
}
