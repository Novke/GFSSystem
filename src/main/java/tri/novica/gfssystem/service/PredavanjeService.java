package tri.novica.gfssystem.service;

import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.modelmapper.ModelMapper;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import tri.novica.gfssystem.dto.aktivnost.UpdateAktivnostNapomenaCmd;
import tri.novica.gfssystem.dto.grupa.GrupaInfo;
import tri.novica.gfssystem.dto.predavanje.*;
import tri.novica.gfssystem.dto.predmet.PredmetInfo;
import tri.novica.gfssystem.entity.*;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.*;
import tri.novica.gfssystem.repository.cas.CekiranjeRepository;
import tri.novica.gfssystem.repository.spec.PredavanjeSpecs;
import tri.novica.gfssystem.service.anketa.AnketaService;
import tri.novica.gfssystem.utility.Brojaci;
import tri.novica.gfssystem.utility.SkolskaGodina;
import tri.novica.gfssystem.utility.Utility;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional
public class PredavanjeService {

    /** Najveći redni broj predavanja (isto ograničenje kao forma na frontu). */
    public static final int MAX_RB = 999;

    /** Polja po kojima lista predavanja sme da se sortira ({@code PageableUtil.proveri}). */
    public static final Set<String> SORT_POLJA = Set.of("datum", "rb", "tema");
    public static final Sort PODRAZUMEVANI_SORT = Sort.by(Sort.Order.desc("datum"), Sort.Order.desc("rb"));

    private final PredavanjeRepository predavanjeRepository;
    private final PredmetRepository predmetRepository;
    private final GrupaRepository grupaRepository;
    private final StudentRepository studentRepository;
    private final AktivnostRepository aktivnostRepository;
    private final CekiranjeRepository cekiranjeRepository;
    private final AnketaService anketaService;
    private final ModelMapper mapper;

    public PredavanjeDetails findById(Long id) {
        return mapper.map(predavanjeRepository.findById(id)
                .orElseThrow(() -> new SystemException("Predavanje ne postoji! ID = " + id, HttpStatus.NOT_FOUND)),
                PredavanjeDetails.class);
    }
    /**
     * Briše predavanje i njegove aktivnosti (kaskada). Domaći vezani za predavanje ostaju, samo im se
     * {@code predavanje} postavlja na null (FK {@code domaci.predavanje_id}).
     */
    public void obrisi(Long id) {
        Predavanje predavanje = predavanjeRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new SystemException("Predavanje ne postoji! ID = " + id, HttpStatus.NOT_FOUND));
        predavanje.getDomaci().forEach(d -> d.setPredavanje(null));
        predavanje.getDomaci().clear();
        predavanjeRepository.flush();
        predavanjeRepository.delete(predavanje);
    }

    /**
     * READ COMMITTED: posle zaključanog reda grupe {@code max(rb)} mora da vidi predavanje koje je drugi zahtev upravo
     * upisao (u REPEATABLE READ bi čitao snimak sa početka transakcije i dao isti broj).
     */
    @org.springframework.transaction.annotation.Transactional(isolation = Isolation.READ_COMMITTED)
    public PredavanjeDetails startPredavanje(StartPredavanjeCmd startPredavanjeCmd) {

        Long predmetId = startPredavanjeCmd.getPredmetId();
        Long grupaId = startPredavanjeCmd.getGrupaId();

        Predmet predmet = predmetRepository.findById(predmetId)
                .orElseThrow(() -> new SystemException("Predmet nije nadjen! ID = " + predmetId, HttpStatus.NOT_FOUND));
        // red grupe zaključan: dva istovremena započinjanja iste grupe dobijaju redom max + 1, ne isti broj
        Grupa grupa = grupaRepository.findByIdForUpdate(grupaId)
                .orElseThrow(() -> new SystemException("Grupa nije pronadjena! ID = " + grupaId, HttpStatus.NOT_FOUND));

        Predavanje predavanje = new Predavanje();
        predavanje.setPredmet(predmet);
        predavanje.setGrupa(grupa);
        predavanje.setDatum(LocalDate.now());
        predavanje.setRb(sledeciRb(grupaId));

        return mapper.map(sacuvaj(predavanje), PredavanjeDetails.class);
    }

    /**
     * Redni broj sledećeg predavanja grupe: najveći broj predavanja te grupe + 1 (1 kad grupa nema predavanje). Brojevi
     * su po grupi, ne po predmetu, jer je jedinstveni ključ {@code (rb, grupa_id)}.
     */
    public int sledeciRb(Long grupaId) {
        Integer poslednji = predavanjeRepository.poslednjiRbGrupe(grupaId);
        return poslednji == null || poslednji < 1 ? 1 : poslednji + 1;
    }

    /** Poslovno pravilo: redni broj je 1-999 i jedinstven u grupi. Predavanje bez grupe se ne proverava (baza ga dozvoljava). */
    private void proveriRb(Predavanje predavanje, int rb) {
        if (rb < 1 || rb > MAX_RB)
            throw new SystemException("Redni broj predavanja mora biti od 1 do " + MAX_RB + ".", HttpStatus.BAD_REQUEST);
        Grupa grupa = predavanje.getGrupa();
        if (grupa != null && predavanjeRepository.existsByGrupaIdAndRbAndIdNot(grupa.getId(), rb, predavanje.getId()))
            throw zauzetRb(grupa, rb);
    }

    private static SystemException zauzetRb(Grupa grupa, int rb) {
        return new SystemException("Grupa " + grupa.getNaziv() + " već ima predavanje broj " + rb + ". Izaberi drugi broj.",
                HttpStatus.BAD_REQUEST);
    }

    /**
     * Upis sa odmah poslatim SQL-om: ako je broj u međuvremenu zauzeo drugi zahtev, jedinstveni ključ {@code (rb, grupa_id)}
     * postaje ista poruka 400 kao provera, a ne 500.
     */
    private Predavanje sacuvaj(Predavanje predavanje) {
        try {
            return predavanjeRepository.saveAndFlush(predavanje);
        } catch (DataIntegrityViolationException e) {
            if (e.getCause() instanceof ConstraintViolationException cve
                    && cve.getKind() == ConstraintViolationException.ConstraintKind.UNIQUE && predavanje.getGrupa() != null)
                throw zauzetRb(predavanje.getGrupa(), predavanje.getRb());
            throw e;
        }
    }

    /**
     * Izmena, posećenost i brisanje zaključavaju red predavanja kao ručne aktivnosti i čekiranje: Hibernate upisuje ceo red,
     * pa bi izmena učitana pre {@code zavrsiPredavanje} ili nove tajne čekiranja vratila staro stanje (bezbednosni pregled).
     */
    public PredavanjeDetails updatePredavanje(Long id, UpdatePredavanjeCmd cmd) {
        Predavanje predavanje = predavanjeRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new SystemException("Predavanje ne postoji! ID = " + id, HttpStatus.NOT_FOUND));

        if (cmd.getRb() != null && cmd.getRb() != predavanje.getRb()) proveriRb(predavanje, cmd.getRb());
        mapper.map(cmd, predavanje);

        return mapper.map(sacuvaj(predavanje), PredavanjeDetails.class);
    }

    public PredavanjeDetails updatePosecenost(Long id){
        Predavanje predavanje = predavanjeRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new SystemException("Predavanje ne postoji! ID = " + id, HttpStatus.NOT_FOUND));

        predavanje.setPosecenost(predavanje.getAktivnosti().size());

        Predavanje updatedPredavanje = predavanjeRepository.save(predavanje);
        return mapper.map(updatedPredavanje, PredavanjeDetails.class);
    }


    public PredavanjeDetails dodajPrisutnog(Long predavanjeId, Long studentId) {
        Predavanje predavanje = predavanjeRepository.findByIdForUpdate(predavanjeId)
                .orElseThrow(() -> new SystemException("Predavanje ne postoji! ID = " + predavanjeId, HttpStatus.NOT_FOUND));
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new SystemException("Student ne postoji! ID = " + studentId, HttpStatus.NOT_FOUND));

        // predavanje bez grupe (grupa_id je nullable) prima svakoga; inace samo grupu i starije generacije
        Grupa grupa = predavanje.getGrupa();
        if (grupa != null && !Utility.smeNaNastavuGrupe(student, grupa))
            throw new SystemException("Student " + student.getIndeks() + " ne pripada grupi " + grupa.getNaziv(), HttpStatus.BAD_REQUEST);

        Aktivnost aktivnost = new Aktivnost(predavanje, student, TipAktivnosti.PRISUSTVO);
        Set<Aktivnost> aktivnosti = predavanje.getAktivnosti();

        // već prisutan (npr. čekirao se QR-om u istoj sekundi): ništa se ne menja, bez greške (spec studentskog dela 4.5)
        if (aktivnosti.stream().anyMatch(a -> a.getStudent().getId().equals(student.getId()))) {
            return mapper.map(predavanje, PredavanjeDetails.class);
        }

        aktivnosti.add(aktivnost);
        predavanje.setAktivnosti(aktivnosti);

        //POSECENOST++
        predavanje.uvecajPosecenost();

        Predavanje saved = predavanjeRepository.save(predavanje);
        return mapper.map(saved, PredavanjeDetails.class);
    }

    public PredavanjeDetails skloniPrisutnog(Long predavanjeId, Long studentId) {
        Predavanje predavanje = predavanjeRepository.findByIdForUpdate(predavanjeId)
                .orElseThrow(() -> new SystemException("Predavanje ne postoji! ID = " + predavanjeId, HttpStatus.NOT_FOUND));
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new SystemException("Student ne postoji! ID = " + studentId, HttpStatus.NOT_FOUND));

        Aktivnost aktivnost = predavanje.getAktivnosti()
                .stream()
                .filter(a -> (a.getStudent().equals(student)))
                .findFirst()
                .orElseThrow(() -> new SystemException("Student nije dodat na predavanje!", HttpStatus.BAD_REQUEST));

        predavanje.getAktivnosti().remove(aktivnost);
        aktivnostRepository.delete(aktivnost);
        // "nije bio tu" znači i "ne prati prezentacije": telefon prestaje da prati čas (spec studentskog dela 4.5)
        cekiranjeRepository.deleteByPredavanjeIdAndStudentId(predavanjeId, studentId);
        //POSECENOST--
        predavanje.umanjiPosecenost();

        Predavanje saved = predavanjeRepository.save(predavanje);
        return mapper.map(saved, PredavanjeDetails.class);
    }

    public PredavanjeDetails dodajZadatak(Long predavanjeId, Long studentId) {
        Predavanje predavanje = predavanjeRepository.findByIdForUpdate(predavanjeId)
                .orElseThrow(() -> new SystemException("Predavanje ne postoji! ID = " + predavanjeId, HttpStatus.NOT_FOUND));
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new SystemException("Student ne postoji! ID = " + studentId, HttpStatus.NOT_FOUND));

        Aktivnost aktivnost = predavanje.getAktivnosti()
                .stream()
                .filter(a -> (a.getStudent().equals(student)))
                .findFirst()
                .orElseThrow(() -> new SystemException("Student nije dodat na predavanje!", HttpStatus.BAD_REQUEST));

        aktivnost.setTip(TipAktivnosti.ZADATAK);

        Predavanje saved = predavanjeRepository.save(predavanje);
        return mapper.map(saved, PredavanjeDetails.class);
    }

    public PredavanjeDetails skloniZadatak(Long predavanjeId, Long studentId) {
        Predavanje predavanje = predavanjeRepository.findByIdForUpdate(predavanjeId)
                .orElseThrow(() -> new SystemException("Predavanje ne postoji! ID = " + predavanjeId, HttpStatus.NOT_FOUND));
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new SystemException("Student ne postoji! ID = " + studentId, HttpStatus.NOT_FOUND));

        Aktivnost aktivnost = predavanje.getAktivnosti()
                .stream()
                .filter(a -> (a.getStudent().equals(student)))
                .findFirst()
                .orElseThrow(() -> new SystemException("Student nije dodat na predavanje!", HttpStatus.BAD_REQUEST));

        aktivnost.setTip(TipAktivnosti.PRISUSTVO);

        Predavanje saved = predavanjeRepository.save(predavanje);
        return mapper.map(saved, PredavanjeDetails.class);
    }

    public PredavanjeDetails dodajZadatakSaZvezdicom(Long predavanjeId, Long studentId) {
        Predavanje predavanje = predavanjeRepository.findByIdForUpdate(predavanjeId)
                .orElseThrow(() -> new SystemException("Predavanje ne postoji! ID = " + predavanjeId, HttpStatus.NOT_FOUND));
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new SystemException("Student ne postoji! ID = " + studentId, HttpStatus.NOT_FOUND));

        Aktivnost aktivnost = predavanje.getAktivnosti()
                .stream()
                .filter(a -> (a.getStudent().equals(student)))
                .findFirst()
                .orElseThrow(() -> new SystemException("Student nije dodat na predavanje!", HttpStatus.BAD_REQUEST));

        aktivnost.setTip(TipAktivnosti.SA_ZVEZDICOM);

        Predavanje saved = predavanjeRepository.save(predavanje);
        return mapper.map(saved, PredavanjeDetails.class);
    }

    public PredavanjeAktivnostInfo updateAktivnostNapomenu(Long id, UpdateAktivnostNapomenaCmd cmd) {
        Long predavanjeId = aktivnostRepository.findPredavanjeIdById(id)
                .orElseThrow(() -> new SystemException("Aktivnost ne postoji!", HttpStatus.NOT_FOUND));
        predavanjeRepository.findByIdForUpdate(predavanjeId);
        Aktivnost aktivnost = aktivnostRepository.findById(id)
                .orElseThrow(() -> new SystemException("Aktivnost ne postoji!", HttpStatus.NOT_FOUND));

        mapper.map(cmd, aktivnost);
        return mapper.map(aktivnostRepository.save(aktivnost), PredavanjeAktivnostInfo.class);
    }

    public List<PredavanjeInfo> pretraziPredavanja(Long predmetId, Long grupaId) {
        return predavanjeRepository.findAllByGrupaIdAndPredmetIdOrderByDatumAsc(grupaId, predmetId)
                .stream().map(
                        predavanje -> mapper.map(predavanje, PredavanjeInfo.class)
                ).toList();
    }

    public PredavanjeDetails zavrsiPredavanje(Long id) {
        Predavanje predavanje = predavanjeRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new SystemException("Predavanje ne postoji! ID = " + id, 404));

        predavanje.setZavrseno(true);
        // tokeni QR-a sa ovog časa više ništa ne vrede (spec studentskog dela 4.3)
        predavanje.setCekiranjeTajna(null);
        predavanje.setCekiranjeTajnaOd(null);
        // otvorene ankete na času dobijaju pravo vreme zatvaranja (brza anketa, spec 3); red predavanja je već zaključan
        anketaService.zatvoriNaKrajuPredavanja(id);
        return mapper.map(predavanje, PredavanjeDetails.class);
    }

    public List<PredavanjeInfo> vratiPredavanjaGrupaPredmet(Long gId, Long pId) {
        predmetRepository.findById(pId)
                .orElseThrow(() -> new SystemException("Predmet ne postoji! ID = " + pId, 404));
        grupaRepository.findById(gId)
                .orElseThrow(() -> new SystemException("Grupa ne postoji! ID = " + gId, 404));

        List<Predavanje> predavanja = predavanjeRepository.findAllByGrupaIdAndPredmetIdOrderByDatumAsc(gId, pId);
        return predavanja.stream().map(
                p -> mapper.map(p, PredavanjeInfo.class)
        ).toList();
    }

    /**
     * Lista predavanja sa filterima i stranicom. {@code pageable} je već prošao {@code PageableUtil.proveri}
     * (REST sloj). Predmet i grupa dolaze u istom upitu, brojači jednim agregatnim upitom po stranici.
     */
    public PagedModel<PredavanjeListItem> pretraga(PredavanjeFilter f, Pageable pageable) {
        SkolskaGodina.proveri(f.godina());
        Specification<Predavanje> spec = Specification.allOf(
                PredavanjeSpecs.zaPrikaz(),
                PredavanjeSpecs.predmet(f.predmetId()),
                PredavanjeSpecs.grupa(f.grupaId()),
                PredavanjeSpecs.godina(f.godina()),
                PredavanjeSpecs.zavrseno(f.zavrseno()),
                PredavanjeSpecs.tema(f.q()),
                PredavanjeSpecs.od(f.od()),
                PredavanjeSpecs.doDatuma(f.doDatuma()));
        Page<Predavanje> strana = predavanjeRepository.findAll(spec, pageable);

        List<Long> ids = strana.map(Predavanje::getId).toList();
        Set<Long> grupaIds = strana.stream().map(Predavanje::getGrupa).filter(Objects::nonNull)
                .map(Grupa::getId).collect(Collectors.toSet());
        List<Object[]> prisutniRedovi = ids.isEmpty() ? List.of() : aktivnostRepository.brojPrisutnihPoPredavanju(ids);
        Map<Long, Long> prisutni = Brojaci.mapa(prisutniRedovi, 1);
        Map<Long, Long> stariji = Brojaci.mapa(prisutniRedovi, 2);
        Map<Long, Long> studenti = Brojaci.poId(grupaIds, studentRepository::brojStudenataPoGrupi);

        return new PagedModel<>(strana.map(p -> uListItem(p, prisutni, stariji, studenti)));
    }

    /** Ručno mapiranje (ModelMapper je STRICT, a brojači nisu polja entiteta). */
    private static PredavanjeListItem uListItem(Predavanje p, Map<Long, Long> prisutni, Map<Long, Long> stariji,
                                              Map<Long, Long> studenti) {
        Grupa g = p.getGrupa();
        long brojStudenata = g == null ? 0 : studenti.getOrDefault(g.getId(), 0L);
        GrupaInfo grupa = g == null ? null : new GrupaInfo(g.getId(), g.getNaziv(), g.getGodinaUpisa(), brojStudenata);
        PredmetInfo predmet = new PredmetInfo(p.getPredmet().getId(), p.getPredmet().getNaziv());
        return new PredavanjeListItem(p.getId(), p.getRb(), p.getDatum(), p.getTema(), p.getZavrseno(), predmet, grupa,
                prisutni.getOrDefault(p.getId(), 0L), stariji.getOrDefault(p.getId(), 0L), brojStudenata);
    }
}
