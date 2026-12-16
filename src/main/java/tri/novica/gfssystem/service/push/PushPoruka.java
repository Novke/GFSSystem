package tri.novica.gfssystem.service.push;

import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Sadržaj push poruke (ugovor API-ja, "Sadržaj push poruke"): JSON {@code {naslov, tekst, putanja, oznaka[, vrsta]}} koji
 * service worker prikazuje. {@code putanja} je relativna putanja aplikacije ({@code student}, {@code student/cas},
 * {@code student/predmet/<id>} (stabilan oblik sa brojem; front ga prevodi u adresu sa šifrom), {@code raspored/termini?od=<datum>}, {@code ?obavestenja=otvori} ili prazna), nikad pun URL;
 * {@code oznaka} zamenjuje staro obaveštenje iste oznake na telefonu. {@code vrsta} je ime vrste reda zvona studenta
 * ({@code VrstaStudentskogObavestenja}, npr. {@code OTKAZAN_CAS}) ili {@code PROBA} za probno obaveštenje studentu: po njoj
 * service worker beleži dodir obaveštenja (spec podataka o učenju 4.1); poruke nastavniku je nemaju, i tada je JSON bajt po
 * bajt kao ranije. Vidi se na
 * zaključanom ekranu, pa nikad ne nosi ocene, imena drugih studenata, razloge odsustva ni tekst koji je student ukucao
 * (sastavljači su u {@code service.push}).
 */
public record PushPoruka(String naslov, String tekst, String putanja, String oznaka, String vrsta) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public PushPoruka {
        naslov = naslov == null ? "" : naslov;
        tekst = tekst == null ? "" : tekst;
        putanja = putanja == null ? "" : putanja;
        oznaka = oznaka == null ? "" : oznaka;
        vrsta = vrsta == null || vrsta.isBlank() ? null : vrsta;
    }

    /** JSON u tačno ovom redosledu polja (UTF-8); {@code vrsta} je poslednja i samo kad postoji. */
    public byte[] json() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("naslov", naslov);
        m.put("tekst", tekst);
        m.put("putanja", putanja);
        m.put("oznaka", oznaka);
        if (vrsta != null) {
            m.put("vrsta", vrsta);
        }
        return JSON.writeValueAsString(m).getBytes(StandardCharsets.UTF_8);
    }
}
