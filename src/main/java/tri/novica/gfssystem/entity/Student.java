package tri.novica.gfssystem.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDate;
import java.util.Objects;
import java.util.Set;

@Entity
@Getter
@Setter
@NoArgsConstructor
@ToString
@Table(name = "studenti", uniqueConstraints = @UniqueConstraint(columnNames = {"index", "godina"}))
public class Student {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String ime;
    /**
     * Vokativ imena za pozdrav ("Ivane", "Savo"), sirov: {@code null} kad nije upisan, da forma, API i Claude vide da ga
     * nema. Pozdrav uvek ide kroz {@link #vokativIliIme()}.
     */
    @Column(length = 40)
    private String vokativ;
    private String prezime;
    private int godina;
    private String indeks;
    private String brojTelefona;
    private String email;
    private LocalDate datumRodjenja;
    @Column(length = 100)
    private String opstina;
    /** Stariji od svoje grupe (promenio smer): samo podsetnik nastavniku pri ocenjivanju, ništa drugo ne menja. */
    @Column(nullable = false)
    private boolean stariji;
    @ManyToOne
    private Grupa grupa;
    @OneToMany(mappedBy = "student")
    private Set<UradjenDomaci> uradjeniDomaci;
    @OneToMany(mappedBy = "student")
    private Set<Aktivnost> aktivnosti;
    @OneToMany(mappedBy = "student")
    private Set<Polaganje> polaganja;

    /** Ime za pozdrav ("Zdravo, Ivane!"): vokativ kad je upisan, inače ime. */
    public String vokativIliIme() {
        return vokativ != null && !vokativ.isBlank() ? vokativ : ime;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Student student = (Student) o;
        if (id != null && student.id != null) return id.equals(student.id);
        return Objects.equals(indeks, student.indeks);
    }

    @Override
    public int hashCode() {
        return Objects.hash(indeks);
    }
}
