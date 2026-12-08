-- V33: nadoknada zastoja online testa (server ili baza nisu radili dok je smena u toku, npr. spot prekid mašine).
-- test_smene.otkucaj = poslednji trenutak kad je server dokazano radio za pokrenutu smenu (postavlja ga „Pokreni“, osvežavaju
-- zakazani posao isteka i zahtevi na test, najviše jednom u 10 s). Razmak veći od 45 s znači zastoj: zajednički rok se pomera
-- za taj razmak jednom (NadoknadaZastoja).
--
-- Aditivno: jedna nullable kolona. Starija slika je ne mapira (validate ignoriše višak kolone) i radi kao pre (bez nadoknade).
-- Idempotentno kao V2-V32 (kolona kroz information_schema + PREPARE).

SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'test_smene' AND COLUMN_NAME = 'otkucaj');
SET @sql := IF(@ima = 0, 'ALTER TABLE `test_smene` ADD COLUMN `otkucaj` datetime(6) DEFAULT NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
