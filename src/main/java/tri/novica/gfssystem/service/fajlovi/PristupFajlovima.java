package tri.novica.gfssystem.service.fajlovi;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tri.novica.gfssystem.entity.fajlovi.FajlPrezentacije;
import tri.novica.gfssystem.entity.fajlovi.KodFajlova;
import tri.novica.gfssystem.entity.uzivo.Prezentacija;
import tri.novica.gfssystem.repository.fajlovi.FajlPrezentacijeRepository;
import tri.novica.gfssystem.repository.uzivo.PrezentacijaRepository;
import tri.novica.gfssystem.service.portal.KontekstStudenta;
import tri.novica.gfssystem.service.portal.KontekstStudenta.Kontekst;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Jedino mesto pravila "ko sme da preuzme fajl uz prezentaciju" (spec fajlova, odeljak 4); REST slojevi ne dupliraju uslove.
 * <ul>
 * <li><b>Čas (kod):</b> fajlovi koda su fajlovi prezentacija izvođenih na predavanju koda (odnosno tog jednog izvođenja)
 * koji su bez slajda ili im je slajd prikazan nekom od tih izvođenja ({@code slajdovi_izvodjenja}). Redosled: prezentacija po
 * prvom početku izvođenja, pa {@code rb}, pa id. Važenje samog koda proverava {@link KodoviFajlova#vazeci}.</li>
 * <li><b>Nalog:</b> student sme sve fajlove prezentacije P (predmet X) kad je X među {@code predmeti(k)} (grupe za X iz
 * {@link Kontekst#grupe(Long)}, sopstvena + dodatne po predmetu, kao portal, nisu prazne) i (a) postoji završeno izvođenje
 * P sa nekom od tih grupa ili (b) P ima oznaku {@code ispit} (priprema za ispit, spec materijala odeljak 5: fajlovi se
 * vide odmah, i pre izvođenja; skidanje oznake odmah vraća pravilo a), a uz tip testa ({@code T14}) tek kad postoji
 * najavljen, neotkazan ispit tog tipa za neku od tih grupa ({@code FajlPrezentacijeRepository.PRIPREMA_VIDLJIVA}, jedini
 * zapis uslova). Slajdovi se ovim ne otvaraju ("ni ranije" važi i
 * za pripremu). Strano ili nepostojeće se ovde vidi kao "ne sme" / prazan spisak; 404 baca pozivalac.</li>
 * <li><b>Mejl:</b> pravilo naloga ili {@link #naVazecemKoduZaStudenta}: fajl je na spisku važećeg koda predavanja (odnosno
 * izvođenja) čija je grupa među grupama studenta za predmet; student druge grupe ne dobija fajl tuđeg časa mejlom.</li>
 * </ul>
 * Vraćeni entiteti imaju inicijalizovane veze (prezentacija, slajd, medij), pa ih {@code FajlMapper} čita i bez sesije.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PristupFajlovima {

    private final FajlPrezentacijeRepository fajlovi;
    private final PrezentacijaRepository prezentacijaRepository;
    private final KontekstStudenta kontekstStudenta;
    private final Clock clock;

    /** Fajlovi važećeg koda, redom iz spec-a; pozivalac je prethodno dobio kod iz {@link KodoviFajlova#vazeci}. */
    public List<FajlPrezentacije> fajloviKoda(KodFajlova k) {
        if (k.getPredavanje() != null) {
            return inicijalizuj(fajlovi.zaPredavanje(k.getPredavanje().getId()));
        }
        if (k.getIzvodjenje() != null) {
            return inicijalizuj(fajlovi.zaIzvodjenje(k.getIzvodjenje().getId()));
        }
        return List.of();
    }

    /** Da li je fajl trenutno na spisku nekog važećeg koda (uživo na času). */
    public boolean naVazecemKodu(long fajlId) {
        LocalDateTime sada = LocalDateTime.now(clock);
        return fajlovi.naKoduPredavanja(fajlId, sada) > 0 || fajlovi.naKoduIzvodjenja(fajlId, sada) > 0;
    }

    /**
     * Mejl uživo: fajl je na spisku važećeg koda predavanja ili izvođenja čija je grupa među grupama studenta za predmet
     * prezentacije (sopstvena + dodatne, kao nalog). Izvođenje bez grupe ovim putem ne daje ništa.
     */
    public boolean naVazecemKoduZaStudenta(long studentId, FajlPrezentacije f) {
        // prezentacija se čita ovde (u transakciji): pozivalac može držati lenji proxy bez sesije
        Optional<Prezentacija> p = prezentacijaRepository.findById(f.getPrezentacija().getId());
        if (p.isEmpty()) return false;
        Set<Long> grupe = grupeZaPredmet(studentId, p.get().getPredmet().getId());
        if (grupe.isEmpty()) return false;
        LocalDateTime sada = LocalDateTime.now(clock);
        return fajlovi.naKoduPredavanjaZaGrupe(f.getId(), sada, grupe) > 0
                || fajlovi.naKoduIzvodjenjaZaGrupe(f.getId(), sada, grupe) > 0;
    }

    /** Pravilo naloga za jedan fajl. */
    public boolean smeNalog(long studentId, FajlPrezentacije f) {
        return nalogOtvaraPrezentaciju(studentId, f.getPrezentacija().getId());
    }

    /**
     * Fajlovi svih prezentacija predmeta koje nalog otvara (pravila a i b), redom
     * {@link FajlPrezentacijeRepository#NALOG_REDOSLED}; prazno kad student ne sluša predmet.
     */
    public List<FajlPrezentacije> zaNalog(long studentId, Long predmetId) {
        Set<Long> grupe = grupeZaPredmet(studentId, predmetId);
        return grupe.isEmpty() ? List.of() : inicijalizuj(fajlovi.zaNalog(predmetId, grupe));
    }

    /** Svi fajlovi jedne prezentacije kad pravilo naloga važi (redom {@code rb}, id), inače prazno. */
    public List<FajlPrezentacije> zaNalogPrezentacije(long studentId, Long prezentacijaId) {
        if (!nalogOtvaraPrezentaciju(studentId, prezentacijaId)) {
            return List.of();
        }
        return inicijalizuj(fajlovi.findAllByPrezentacijaIdOrderByRbAscIdAsc(prezentacijaId));
    }

    /**
     * Prezentacije predmeta sa fajlom koje nalog otvara: id -> kad je održana grupama studenta ({@code null} za neodržanu
     * pripremu za ispit), redom kao {@link #zaNalog} (pomoć za {@code FajloviPrezentacije}).
     */
    public LinkedHashMap<Long, LocalDateTime> otvoreneZaNalog(long studentId, Long predmetId) {
        LinkedHashMap<Long, LocalDateTime> rez = new LinkedHashMap<>();
        Set<Long> grupe = grupeZaPredmet(studentId, predmetId);
        if (!grupe.isEmpty()) {
            for (FajlPrezentacijeRepository.Otvorena o : fajlovi.otvorene(predmetId, grupe)) {
                rez.put(o.getPrezentacijaId(), o.getOdrzana());
            }
        }
        return rez;
    }

    private boolean nalogOtvaraPrezentaciju(long studentId, Long prezentacijaId) {
        if (prezentacijaId == null) return false;
        Optional<Prezentacija> p = prezentacijaRepository.findById(prezentacijaId);
        if (p.isEmpty()) return false;
        Set<Long> grupe = grupeZaPredmet(studentId, p.get().getPredmet().getId());
        if (grupe.isEmpty()) return false;
        return fajlovi.pripremaVidljiva(prezentacijaId, grupe) > 0 || fajlovi.zavrsenaZaGrupe(prezentacijaId, grupe) > 0;
    }

    /** Naziv i datum ispita pripreme kako ih student vidi. */
    public record IspitPripreme(String naziv, LocalDate datum) {
    }

    /**
     * Ispit pripreme na nalogu ({@code T14}): uz tip testa i naziv i datum su iz zakazanog ispita tog tipa za grupe studenta
     * ({@link FajlPrezentacijeRepository#ZAKAZAN_ISPIT_ID}); bez tipa, ili dok takvog ispita nema, uneti na prezentaciji.
     */
    public IspitPripreme ispitPripreme(long studentId, Prezentacija p) {
        IspitPripreme unet = new IspitPripreme(p.getIspit(), p.getIspitDatum());
        if (p.getIspitTipTestaId() == null) return unet;
        Set<Long> grupe = grupeZaPredmet(studentId, p.getPredmet().getId());
        if (grupe.isEmpty()) return unet;
        return fajlovi.zakazanIspit(p.getId(), grupe, LocalDate.now(clock))
                .map(z -> new IspitPripreme(z.getNaziv(), z.getDatum())).orElse(unet);
    }

    /**
     * Nastavniku ({@code PrezentacijaInfo.ispitVidljiv}): priprema bez tipa se vidi odmah; sa tipom kad u predmetu postoji
     * najavljen, neotkazan ispit tog tipa (bilo koje grupe).
     */
    public boolean pripremaVidljivaNekojGrupi(Prezentacija p) {
        return p.getIspitTipTestaId() == null || fajlovi.zakazanIspitPripreme(p.getId()) > 0;
    }

    /** Grupe studenta za predmet, prazno kad student predmet ne sluša (kao {@code KontekstStudenta.zaPredmet}, bez 404). */
    private Set<Long> grupeZaPredmet(long studentId, Long predmetId) {
        if (predmetId == null) return Set.of();
        Kontekst k = kontekstStudenta.kontekst(studentId);
        if (kontekstStudenta.predmeti(k).stream().noneMatch(p -> p.id().equals(predmetId))) return Set.of();
        return k.grupe(predmetId);
    }

    private static List<FajlPrezentacije> inicijalizuj(List<FajlPrezentacije> lista) {
        for (FajlPrezentacije f : lista) {
            f.getPrezentacija().getNaziv();
            if (f.getSlajd() != null) f.getSlajd().getRb();
            f.getMedij().getVelicina();
        }
        return lista;
    }
}
