-- V35: šifra predmeta (spec docs/superpowers/specs/2026-12-07-sifra-predmeta-student-design.md u GFS-deploy, odeljak 3).
-- predmeti.sifra: Novicina oznaka predmeta za adresu studentskog dela (/student/uupr/ispiti), 2-6 znakova A-Z i 0-9, bar
-- jedno slovo, čuva se velikim slovima (kanonski oblik; pravilo i rezervisane reči proverava servis, utility/SifraPredmeta).
-- NULL = predmet još nema šifru (postojeći predmeti dok je Novica ne upiše; studenti tada vide /student/<id>). Jedinstvena:
-- MySQL dozvoljava više NULL vrednosti u jedinstvenom indeksu. Migracija ne izmišlja šifre.
-- Broj: V35 je sledeći slobodan na origin/staging (V34 = podaci o učenju); otvorena grana feature/ucionica-racunari
-- takođe tvrdi V34/V35, pa onaj koji se spaja drugi pomera broj. scripts/provera-migracija.sh (CI) odbija dupli broj.
-- Aditivno: jedna nullable kolona i indeks. Rollback (stara slika, pre V35): ddl-auto=validate ne proverava novu kolonu,
-- Flyway preskače budući V35; stara slika šifru ne čita i ne piše (POST /predmeti stare slike pravi predmet bez šifre).
-- Idempotentno kao V2-V34: kolona i indeks preko information_schema + PREPARE.

-- ---------------------------------------------------------------- predmeti: sifra
SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'predmeti' AND COLUMN_NAME = 'sifra');
SET @sql := IF(@ima = 0, 'ALTER TABLE `predmeti` ADD COLUMN `sifra` varchar(6) NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- ---------------------------------------------------------------- predmeti: uk_predmeti_sifra
SET @ima := (SELECT COUNT(*) FROM information_schema.STATISTICS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'predmeti' AND INDEX_NAME = 'uk_predmeti_sifra');
SET @sql := IF(@ima = 0, 'ALTER TABLE `predmeti` ADD UNIQUE KEY `uk_predmeti_sifra` (`sifra`)', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
