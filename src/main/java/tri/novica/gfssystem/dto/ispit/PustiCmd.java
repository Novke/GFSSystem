package tri.novica.gfssystem.dto.ispit;

import java.util.List;

/** „Pusti u ovu smenu”: {@code testIds} {@code null} = studentovi testovi (van spiska: svi testovi ispita). */
public record PustiCmd(List<Long> testIds) {
}
