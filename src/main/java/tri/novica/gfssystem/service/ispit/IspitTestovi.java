package tri.novica.gfssystem.service.ispit;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tri.novica.gfssystem.dto.test.online.StanjeOnline;
import tri.novica.gfssystem.entity.Test;
import tri.novica.gfssystem.entity.test.TestSmena;
import tri.novica.gfssystem.repository.TestRepository;
import tri.novica.gfssystem.repository.test.TestSmenaRepository;
import tri.novica.gfssystem.service.test.StanjeTesta;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Napravljeni online testovi ispita (par smena × test ispita) sa smenom online testa; čita se u pozivaočevoj transakciji. */
@Component
@RequiredArgsConstructor
public class IspitTestovi {

    /** Napravljen test sa svojom (jedinom) smenom online testa. */
    public record Napravljen(Test test, TestSmena smena) {
        public StanjeOnline stanje() {
            return StanjeTesta.stanje(smena);
        }

        public Long ispitSmenaId() {
            return test.getIspitSmenaId();
        }

        public Long ispitTestId() {
            return test.getIspitTestId();
        }
    }

    /** Skup napravljenih testova jednog ispita. */
    public record Skup(List<Napravljen> svi) {
        public Optional<Napravljen> za(Long smenaId, Long ispitTestId) {
            return svi.stream().filter(n -> n.ispitSmenaId().equals(smenaId) && n.ispitTestId().equals(ispitTestId))
                    .findFirst();
        }

        public List<Napravljen> smene(Long smenaId) {
            return svi.stream().filter(n -> n.ispitSmenaId().equals(smenaId)).toList();
        }

        public List<Long> idTestova() {
            return svi.stream().map(n -> n.test().getId()).sorted().toList();
        }

        public boolean prazan() {
            return svi.isEmpty();
        }

        public List<StanjeOnline> stanja() {
            return svi.stream().map(Napravljen::stanje).toList();
        }
    }

    private final TestRepository testovi;
    private final TestSmenaRepository smene;

    public Skup ispita(Long ispitId) {
        return ispita(List.of(ispitId)).getOrDefault(ispitId, new Skup(List.of()));
    }

    public Map<Long, Skup> ispita(Collection<Long> ispitIds) {
        if (ispitIds.isEmpty()) return Map.of();
        List<Object[]> redovi = testovi.ispita(ispitIds);
        List<Long> ids = redovi.stream().map(r -> ((Test) r[1]).getId()).toList();
        Map<Long, TestSmena> poTestu = ids.isEmpty() ? Map.of() : smene.findByTestIdIn(ids).stream()
                .collect(Collectors.toMap(TestSmena::getTestId, Function.identity(), (a, b) -> a.getRb() <= b.getRb() ? a : b,
                        HashMap::new));
        Map<Long, List<Napravljen>> m = new LinkedHashMap<>();
        for (Object[] r : redovi) {
            Test t = (Test) r[1];
            m.computeIfAbsent(((Number) r[0]).longValue(), k -> new ArrayList<>()).add(new Napravljen(t, poTestu.get(t.getId())));
        }
        Map<Long, Skup> ishod = new HashMap<>();
        m.forEach((k, v) -> ishod.put(k, new Skup(v)));
        return ishod;
    }
}
