package tri.novica.gfssystem.entity.ucenje;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * Sažetak jedne posete strani naloga ({@code posete_ucenja}, spec podataka o učenju 4.2), kako ga javlja pregledač: jedan red
 * po (student, {@code poseta}), gde je {@code poseta} slučajan id pregledača. Brojevi su zbirni (ukupno do sada); ponovljen
 * sažetak se spaja ({@code GREATEST} po brojevima, unija lista). {@code vidjeniSlajdovi} i {@code otkriveniTacni} su MySQL
 * {@code json} kolone sa JSON listom id-jeva slajdova (najviše 200), ovde kao tekst; MySQL ih vraća u normalizovanom zapisu
 * ({@code [1, 2]}), pa ih čitaoci parsiraju, a ne porede kao string. {@code predmetId} je bez FK; brisanje studenta briše
 * i njegove posete (FK {@code ON DELETE CASCADE}).
 */
@Entity
@Table(name = "posete_ucenja")
@Getter @Setter @NoArgsConstructor
public class PosetaUcenja {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "student_id", nullable = false)
    private Long studentId;
    @Column(nullable = false, length = 40)
    private String poseta;
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private VrstaPosete vrsta;
    @Column(name = "predmet_id")
    private Long predmetId;
    @Column(name = "objekat_id", nullable = false)
    private Long objekatId;
    @Column(nullable = false)
    private LocalDateTime pocetak;
    @Column(nullable = false)
    private LocalDateTime poslednjiSignal;
    @Column(nullable = false)
    private int aktivnoSekundi;
    @Column(nullable = false)
    private int ukupnoSekundi;
    @JdbcTypeCode(SqlTypes.SMALLINT)
    private Integer slajdovaUkupno;
    @JdbcTypeCode(SqlTypes.SMALLINT)
    private Integer slajdovaVidjeno;
    @JdbcTypeCode(SqlTypes.SMALLINT)
    private Integer najdaljiSlajd;
    @Column(columnDefinition = "json")
    private String vidjeniSlajdovi;
    @JdbcTypeCode(SqlTypes.SMALLINT)
    private Integer tacnihOtkriveno;
    @Column(columnDefinition = "json")
    private String otkriveniTacni;
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(length = 12)
    private RezimPosete rezim;
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(length = 12)
    private UredjajUcenja uredjaj;
}
