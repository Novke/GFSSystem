package tri.novica.gfssystem.entity.fajltest;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/** Ocena jednog zahteva na primerku ({@code UNIQUE(primerak_id, rb)}); naziv i najviše poena su u prepisu testa ({@link TestFajlDefinicija}). */
@Entity
@Table(name = "test_primerak_zahtevi")
@Getter @Setter @NoArgsConstructor
public class PrimerakZahtev {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "primerak_id", nullable = false)
    private Long primerakId;
    @Column(nullable = false)
    private int rb;
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR) @Column(nullable = false, length = 16)
    private StanjeZahteva stanje;
    private Double udeo;
    private Double poeni;
    private Double rucniPoeni;
    @Column(length = 500)
    private String napomena;
    /** JSON {@code Nalaz} (spec 6.4). */
    @Column(columnDefinition = "mediumtext")
    private String nalaz;
    @Column(name = "fajl_id")
    private Long fajlId;
    private LocalDateTime ocenjeno;
    @Column(nullable = false)
    private int verzijaProvere;

    /** Važeći poeni: ručni pobeđuju automatske; {@code null} = čeka nastavnika. */
    public Double vazeciPoeni() {
        return rucniPoeni != null ? rucniPoeni : poeni;
    }

    /** Pregled nije uspeo, a nastavnik još nije upisao poene. */
    public boolean cekaNastavnika() {
        return stanje == StanjeZahteva.GRESKA_PROVERE && rucniPoeni == null;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        return o instanceof PrimerakZahtev that && id != null && id.equals(that.getId());
    }

    @Override
    public int hashCode() {
        return PrimerakZahtev.class.hashCode();
    }
}
