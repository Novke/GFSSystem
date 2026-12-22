package tri.novica.gfssystem.entity.ispit;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * Zahtev za ulaz van svoje smene (V38, spec 6): {@code smenaId} = trenutna smena kad je nastao, {@code smenaStudentaId} = smena u
 * kojoj je student tada bio raspoređen ({@code null}: nije bio na spisku ili bez smene). Jedan otvoren ({@code CEKA}) po studentu i
 * ispitu (provera pod zaključanim redom ispita).
 */
@Entity
@Table(name = "ispit_zahtevi")
@Getter @Setter @NoArgsConstructor
public class IspitZahtev {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "ispit_id", nullable = false)
    private Long ispitId;
    @Column(name = "student_id", nullable = false)
    private Long studentId;
    @Column(name = "smena_id", nullable = false)
    private Long smenaId;
    @Column(name = "smena_studenta_id")
    private Long smenaStudentaId;
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR) @Column(nullable = false, length = 20)
    private StanjeZahteva stanje;
    @Column(nullable = false)
    private LocalDateTime kreirano;
    private LocalDateTime resen;
}
