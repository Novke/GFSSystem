-- V31: priprema za ispit (spec docs/superpowers/specs/2026-12-07-materijali-ispiti-design.md u GFS-deploy, odeljak 3).
-- prezentacije.ispit: naziv ispita za koji je prezentacija priprema ("1. kolokvijum", "Teorija, 1. kolokvijum"), do 80
-- znakova; NULL = obična prezentacija sa časa. prezentacije.ispit_datum: datum ispita, nije obavezan, postoji samo uz ispit
-- (proverava servis, PATCH /prezentacije/{id}/ispit). Fajlovi pripreme se na nalogu vide svim studentima predmeta odmah
-- (PristupFajlovima, pravilo b); slajdovi i dalje tek posle završenog izvođenja sa grupom ("ni ranije").
-- Broj: V31 je sledeći slobodan na origin/staging; otvoreni GFSSystem #61 (online testovi) na svojoj grani takođe tvrdi
-- V31, pa onaj koji se spaja drugi pomera broj. scripts/provera-migracija.sh (CI) odbija dupli broj.
-- Aditivno: dve nullable kolone. Rollback (stara slika, pre V31): ddl-auto=validate ne proverava nove kolone, Flyway
-- preskače budući V31; stara slika oznaku ne čita (fajlovi neodržane pripreme tada nestaju sa naloga), a njen PUT
-- prezentacije je ne dira.
-- Idempotentno kao V2-V30: kolone preko information_schema + PREPARE (MySQL 8.0 nema ADD COLUMN IF NOT EXISTS).

-- ---------------------------------------------------------------- prezentacije: ispit
SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'prezentacije' AND COLUMN_NAME = 'ispit');
SET @sql := IF(@ima = 0, 'ALTER TABLE `prezentacije` ADD COLUMN `ispit` varchar(80) NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- ---------------------------------------------------------------- prezentacije: ispit_datum
SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'prezentacije' AND COLUMN_NAME = 'ispit_datum');
SET @sql := IF(@ima = 0, 'ALTER TABLE `prezentacije` ADD COLUMN `ispit_datum` date NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
