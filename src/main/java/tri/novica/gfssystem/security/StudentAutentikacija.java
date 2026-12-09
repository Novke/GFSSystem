package tri.novica.gfssystem.security;

import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

/**
 * Student prijavljen zapamćenim uređajem ({@code gfs_student}); uloga {@code ROLE_STUDENT}. Nosi id studenta i
 * uređaja (za "odjavi ovaj uređaj") i da li je uređaj sesija računara u učionici ({@code RACUNAR}: sme samo test,
 * {@link RacunarSamoTestFilter}). Pravi je {@code GfsAutentikacijaFilter} kad uređaj važi (studentska grana stiže sa
 * studentskom prijavom).
 */
public final class StudentAutentikacija extends AbstractAuthenticationToken {

    private final Long studentId;
    private final Long uredjajId;
    private final boolean racunar;

    public StudentAutentikacija(Long studentId, Long uredjajId) {
        this(studentId, uredjajId, false);
    }

    public StudentAutentikacija(Long studentId, Long uredjajId, boolean racunar) {
        super(AuthorityUtils.createAuthorityList("ROLE_STUDENT"));
        this.studentId = studentId;
        this.uredjajId = uredjajId;
        this.racunar = racunar;
        setAuthenticated(true);
    }

    public Long studentId() {
        return studentId;
    }

    public Long uredjajId() {
        return uredjajId;
    }

    /** Uređaj je sesija RACUNAR (prijava računara u učionici, {@code NacinPrijave.RACUNAR}). */
    public boolean racunar() {
        return racunar;
    }

    @Override
    public Object getCredentials() {
        return null;
    }

    @Override
    public Object getPrincipal() {
        return studentId;
    }

    @Override
    public String getName() {
        return "student-" + studentId;
    }

    /** Student ovog zahteva, prazno kad zahtev nije studentski. */
    public static Optional<StudentAutentikacija> trenutna() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a instanceof StudentAutentikacija s ? Optional.of(s) : Optional.empty();
    }
}
