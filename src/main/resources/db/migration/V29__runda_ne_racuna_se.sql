-- V29: runda koja se ne računa (spec docs/superpowers/specs/2026-12-02-runda-ne-racuna-se-design.md u wrapper repou).
-- pitanje_runde.ne_racuna_se: nastavnik je rundu isključio iz računice (rang tačnosti, tačnost na telefonu, poeni
-- takmičenja), npr. zadatak preskočen na času; runda i odgovori ostaju i vide se u pregledu izvođenja. Važi kad je to
-- poslednja runda slajda (samo ona se ionako računa).
-- Broj: proveri origin/staging pre merge-a; scripts/provera-migracija.sh (CI) odbija dupli broj.
-- Aditivno: nova kolona ima DDL DEFAULT 0, pa upis stare slike prolazi. Rollback (stara slika, pre V29):
-- ddl-auto=validate ne proverava novu kolonu; isključene runde se tada opet računaju.
-- Idempotentno kao V2-V28.

SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'pitanje_runde' AND COLUMN_NAME = 'ne_racuna_se');
SET @sql := IF(@ima = 0, 'ALTER TABLE `pitanje_runde` ADD COLUMN `ne_racuna_se` bit(1) NOT NULL DEFAULT b''0''', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
