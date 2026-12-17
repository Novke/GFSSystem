-- V37: vokativ imena studenta za pozdrav (spec docs/superpowers/specs/2026-12-16-mejl-dobrodoslice-design.md u GFS-deploy,
-- odeljak "Vokativ imena").
-- Broj: ide uz V36 (pozivi studenata) iz iste grane.
--
-- studenti.vokativ: "Ivane", "Savo"; null = nije upisan, pozdrav tada koristi ime (Student.vokativIliIme). Upisuje ga
--   nastavnik u formi studenta ili Claude kroz MCP; javni /upis ga ne pita. Postojeći studenti ostaju bez vokativa.
--
-- Aditivno: jedna nullable kolona. Starija slika je ne mapira (ddl-auto=validate ignoriše višak kolona) i pozdravlja
-- imenom kao pre; vraćanje unazad ne traži rad na bazi. Idempotentno kao V2 (information_schema + PREPARE).

SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'studenti' AND COLUMN_NAME = 'vokativ');
SET @sql := IF(@ima = 0, 'ALTER TABLE `studenti` ADD COLUMN `vokativ` varchar(40) DEFAULT NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
