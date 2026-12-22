package tri.novica.gfssystem.entity.ispit;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tri.novica.gfssystem.entity.Student;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Red spiska ispita (V38): student, njegova smena ({@code null} = još bez smene) i testovi ispita koje polaže
 * ({@code ispit_student_testovi}). Smena na spisku je izvor istine (odluka T13/1); posle pripreme testova primerak studenta
 * je u testovima te smene, a oba menja samo {@code IspitPremestanje}.
 */
@Entity
@Table(name = "ispit_studenti")
@Getter @Setter @NoArgsConstructor
public class IspitStudent {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "ispit_id", nullable = false)
    private Long ispitId;
    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "student_id", nullable = false)
    private Student student;
    @Column(name = "smena_id")
    private Long smenaId;
    @Enumerated(EnumType.STRING) @JdbcTypeCode(SqlTypes.VARCHAR) @Column(nullable = false, length = 20)
    private IzvorNaIspitu izvor;
    private LocalDateTime prijavljen;
    @Column(nullable = false)
    private LocalDateTime kreirano;
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "ispit_student_testovi", joinColumns = @JoinColumn(name = "ispit_student_id"))
    @Column(name = "ispit_test_id", nullable = false)
    private Set<Long> testIds = new LinkedHashSet<>();
}
