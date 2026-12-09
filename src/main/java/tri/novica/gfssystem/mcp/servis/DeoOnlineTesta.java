package tri.novica.gfssystem.mcp.servis;

/** Deo online testa za alat {@code online_test}. */
public enum DeoOnlineTesta {
    /** Priprema i tok: stavke, izbor varijanti (bez ključa), smena, podešavanja. */
    TEST,
    /** Konzola: ko je ušao, predao, znaci, po stranama. */
    KONZOLA,
    /** Tabela rezultata po studentu i zadatku, po stranama. */
    REZULTATI,
    /** Pregled po odgovorima (varijanta, polje, grupe istih odgovora) sa važećim ispravkama ključa, po stranama. */
    ODGOVORI,
    /** Jedan primerak studenta sa unetim odgovorima, ocenom i događajima. */
    PRIMERAK
}
