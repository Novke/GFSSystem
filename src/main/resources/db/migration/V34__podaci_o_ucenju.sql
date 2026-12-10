-- V34: podaci o učenju (spec docs/superpowers/specs/2026-12-04-podaci-o-ucenju-design.md u GFS-deploy, odeljci 4.1-4.4).
-- Broj je privremen: plan je računao na V33, ali V33 je na staging-u već "otkucaj smene" online testa; pri spajanju u
-- staging dobija sledeći slobodan broj (proveriti origin/staging i scripts/provera-migracija.sh).
--
-- dogadjaji_ucenja: dnevnik događaja koje server upisuje posle uspešnog zahteva studenta u nalogu (otvorena strana predmeta,
--   prezentacija, ocena, fajl, rezultat testa, NALOG najviše jednom u 10 min po uređaju...); vreme je datetime(3) iz Clock-a,
--   predmet_id samo radi analize (bez FK), detalj je kratka oznaka, nikad slobodan tekst; uredjaj TELEFON | RACUNAR | UCIONICA.
-- posete_ucenja: sažetak posete strani naloga koji javlja pregledač (aktivno i ukupno vreme, viđeni slajdovi, otkriveni
--   tačni odgovori); jedan red po (student, poseta = slučajan id pregledača), ponovljen sažetak se spaja; liste su JSON.
--   poseta je utf8mb4_bin (kao izdavac/subjekat u V14): neproziran id koji se poredi bajt po bajt, "abc" i "ABC" su
--   dve posete i za UNIQUE ključ.
-- vezbanja + nivo, razlog (PRVI | NIVO | NOVI), prva_provera, poslednja_provera, resenje_vreme, prvo_uneto (JSON polja, do
--   2 000 znakova): sve nullable, stari redovi ostaju kakvi jesu.
-- stanje_materijala: stanje materijala predmeta jednom nedeljno (nedelja = ponedeljak), bez studenata; upisano = kad je
--   posao upisao ili poslednji put osvežio red (datetime(3) iz Clock-a), pa se nadoknada posle starta u četvrtak razlikuje od
--   ponedeljka u 4:30; red bez njega dobija trenutno vreme baze.
-- Nijedna nova tabela ne nosi ime, indeks, mejl, IP, User-Agent ni slobodan tekst, samo student_id; brisanje studenta
-- (odnosno predmeta za stanje_materijala) briše i njegove redove (ON DELETE CASCADE).
--
-- Aditivno: nove tabele i nullable kolone vezbanja. Starija slika ih ne mapira (ddl-auto=validate ignoriše višak kolona i
-- tabela) i radi kao pre (ništa ne beleži, nove kolone vežbanja ostaju prazne); vraćanje unazad ne traži rad na bazi.
-- Idempotentno kao V2-V33 (CREATE TABLE IF NOT EXISTS, kolone kroz information_schema + PREPARE).

-- ---------------------------------------------------------------- dogadjaji_ucenja
CREATE TABLE IF NOT EXISTS `dogadjaji_ucenja` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `student_id` bigint NOT NULL,
  `vreme` datetime(3) NOT NULL,
  `vrsta` varchar(30) NOT NULL,
  `predmet_id` bigint DEFAULT NULL,
  `objekat_id` bigint DEFAULT NULL,
  `detalj` varchar(40) DEFAULT NULL,
  `uredjaj` varchar(12) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_dogadjaji_ucenja_student_vreme` (`student_id`, `vreme`),
  KEY `idx_dogadjaji_ucenja_vrsta_objekat` (`vrsta`, `objekat_id`),
  CONSTRAINT `fk_dogadjaji_ucenja_student` FOREIGN KEY (`student_id`) REFERENCES `studenti` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------- posete_ucenja
CREATE TABLE IF NOT EXISTS `posete_ucenja` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `student_id` bigint NOT NULL,
  `poseta` varchar(40) COLLATE utf8mb4_bin NOT NULL,
  `vrsta` varchar(20) NOT NULL,
  `predmet_id` bigint DEFAULT NULL,
  `objekat_id` bigint NOT NULL,
  `pocetak` datetime(3) NOT NULL,
  `poslednji_signal` datetime(3) NOT NULL,
  `aktivno_sekundi` int NOT NULL DEFAULT 0,
  `ukupno_sekundi` int NOT NULL DEFAULT 0,
  `slajdova_ukupno` smallint DEFAULT NULL,
  `slajdova_vidjeno` smallint DEFAULT NULL,
  `najdalji_slajd` smallint DEFAULT NULL,
  `vidjeni_slajdovi` json DEFAULT NULL,
  `tacnih_otkriveno` smallint DEFAULT NULL,
  `otkriveni_tacni` json DEFAULT NULL,
  `rezim` varchar(12) DEFAULT NULL,
  `uredjaj` varchar(12) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_posete_ucenja_student_poseta` (`student_id`, `poseta`),
  KEY `idx_posete_ucenja_student_pocetak` (`student_id`, `pocetak`),
  CONSTRAINT `fk_posete_ucenja_student` FOREIGN KEY (`student_id`) REFERENCES `studenti` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------- stanje_materijala
CREATE TABLE IF NOT EXISTS `stanje_materijala` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `predmet_id` bigint NOT NULL,
  `nedelja` date NOT NULL,
  `prezentacija` int NOT NULL DEFAULT 0,
  `slajdova` int NOT NULL DEFAULT 0,
  `priprema` int NOT NULL DEFAULT 0,
  `fajlova` int NOT NULL DEFAULT 0,
  `aktivnih_varijanti` int NOT NULL DEFAULT 0,
  `otvorenih_tipova` int NOT NULL DEFAULT 0,
  `izvodjenja` int NOT NULL DEFAULT 0,
  `predavanja` int NOT NULL DEFAULT 0,
  `upisano` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_stanje_materijala_predmet_nedelja` (`predmet_id`, `nedelja`),
  CONSTRAINT `fk_stanje_materijala_predmet` FOREIGN KEY (`predmet_id`) REFERENCES `predmeti` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- tabela iz rane verzije V34 (pre kolone upisano): dodaje se, postojeći redovi dobijaju trenutno vreme
SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'stanje_materijala' AND COLUMN_NAME = 'upisano');
SET @sql := IF(@ima = 0,
               'ALTER TABLE `stanje_materijala` ADD COLUMN `upisano` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)',
               'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- ---------------------------------------------------------------- vezbanja: nove kolone
SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'vezbanja' AND COLUMN_NAME = 'nivo');
SET @sql := IF(@ima = 0, 'ALTER TABLE `vezbanja` ADD COLUMN `nivo` tinyint DEFAULT NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'vezbanja' AND COLUMN_NAME = 'razlog');
SET @sql := IF(@ima = 0, 'ALTER TABLE `vezbanja` ADD COLUMN `razlog` varchar(10) DEFAULT NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'vezbanja' AND COLUMN_NAME = 'prva_provera');
SET @sql := IF(@ima = 0, 'ALTER TABLE `vezbanja` ADD COLUMN `prva_provera` datetime(6) DEFAULT NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'vezbanja' AND COLUMN_NAME = 'poslednja_provera');
SET @sql := IF(@ima = 0, 'ALTER TABLE `vezbanja` ADD COLUMN `poslednja_provera` datetime(6) DEFAULT NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'vezbanja' AND COLUMN_NAME = 'resenje_vreme');
SET @sql := IF(@ima = 0, 'ALTER TABLE `vezbanja` ADD COLUMN `resenje_vreme` datetime(6) DEFAULT NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'vezbanja' AND COLUMN_NAME = 'prvo_uneto');
SET @sql := IF(@ima = 0, 'ALTER TABLE `vezbanja` ADD COLUMN `prvo_uneto` varchar(2000) DEFAULT NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
