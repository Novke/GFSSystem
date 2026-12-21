-- V38: test sa fajlom (test iz Worda); spec docs/superpowers/specs/2026-12-21-word-test-design.md u GFS-deploy, odeljak 3.
--
-- fajl_zadaci: definicija (uputstvo, zahtevi i sidra kao JSON) i početni .docx (red + fajl pod gfs.mediji.dir).
-- testovi.fajl_zadatak_id: test sa fajlom = ONLINE test sa ovom kolonom (RESTRICT: korišćen zadatak se arhivira, ne briše).
-- test_fajl_definicije: prepis zadatka na testu; sve što test radi čita prepis, pa izmena zadatka ne dira održan test.
-- test_primerci: pecat (oznaka upisana u preuzeti fajl), fajl_preuzet, bez_pecata_dozvoljeno.
-- test_predati_fajlovi: svako otpremanje; važi poslednji DOCX. test_primerak_zahtevi: ocena po zahtevu (naziv i
--   najviše poena su u prepisu po rb, nalaz je JSON). test_zalbe: najviše jedna po zahtevu.
--
-- Aditivno: nove tabele, nullable kolone i kolona sa DDL podrazumevanom vrednošću. Starija slika se diže i radi, ali test sa
-- fajlom vidi kao online test bez zadataka: pre vraćanja preko V38 takve testove ne pokretati.
-- Idempotentno kao V2 (CREATE TABLE IF NOT EXISTS; kolone, ključevi i FK kroz information_schema + PREPARE).

CREATE TABLE IF NOT EXISTS `fajl_zadaci` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `predmet_id` bigint NOT NULL,
  `naziv` varchar(200) NOT NULL,
  `uputstvo` mediumtext NOT NULL,
  `zahtevi` mediumtext NOT NULL,
  `sidra` mediumtext NOT NULL,
  `trajanje_min` int NOT NULL,
  `trazi_pdf` bit(1) NOT NULL DEFAULT b'0',
  `pocetni_naziv` varchar(200) NOT NULL,
  `pocetni_putanja` varchar(300) NOT NULL,
  `pocetni_sha256` char(64) NOT NULL,
  `pocetni_velicina` bigint NOT NULL,
  `arhiviran` bit(1) NOT NULL DEFAULT b'0',
  `napravljen` datetime(6) NOT NULL,
  `izmenjen` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_fajl_zadaci_predmet` (`predmet_id`, `arhiviran`),
  CONSTRAINT `fk_fajl_zadaci_predmet` FOREIGN KEY (`predmet_id`) REFERENCES `predmeti` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------- testovi.fajl_zadatak_id
SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'testovi' AND COLUMN_NAME = 'fajl_zadatak_id');
SET @sql := IF(@ima = 0, 'ALTER TABLE `testovi` ADD COLUMN `fajl_zadatak_id` bigint DEFAULT NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @ima := (SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'testovi' AND CONSTRAINT_NAME = 'fk_testovi_fajl_zadatak');
SET @sql := IF(@ima = 0, 'ALTER TABLE `testovi` ADD CONSTRAINT `fk_testovi_fajl_zadatak` FOREIGN KEY (`fajl_zadatak_id`) REFERENCES `fajl_zadaci` (`id`)', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

CREATE TABLE IF NOT EXISTS `test_fajl_definicije` (
  `test_id` bigint NOT NULL,
  `naziv` varchar(200) NOT NULL,
  `uputstvo` mediumtext NOT NULL,
  `zahtevi` mediumtext NOT NULL,
  `sidra` mediumtext NOT NULL,
  `trazi_pdf` bit(1) NOT NULL DEFAULT b'0',
  `pocetni_naziv` varchar(200) NOT NULL,
  `pocetni_putanja` varchar(300) NOT NULL,
  `pocetni_sha256` char(64) NOT NULL,
  `pocetni_velicina` bigint NOT NULL,
  `bez_pecata` varchar(20) NOT NULL DEFAULT 'PRIMI_SA_OZNAKOM',
  `prepisano` datetime(6) NOT NULL,
  PRIMARY KEY (`test_id`),
  KEY `idx_test_fajl_definicije_putanja` (`pocetni_putanja`),
  CONSTRAINT `fk_test_fajl_definicije_test` FOREIGN KEY (`test_id`) REFERENCES `testovi` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------- test_primerci
SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'test_primerci' AND COLUMN_NAME = 'pecat');
SET @sql := IF(@ima = 0, 'ALTER TABLE `test_primerci` ADD COLUMN `pecat` char(32) DEFAULT NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @ima := (SELECT COUNT(*) FROM information_schema.STATISTICS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'test_primerci' AND INDEX_NAME = 'uk_test_primerci_pecat');
SET @sql := IF(@ima = 0, 'ALTER TABLE `test_primerci` ADD UNIQUE KEY `uk_test_primerci_pecat` (`pecat`)', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'test_primerci' AND COLUMN_NAME = 'fajl_preuzet');
SET @sql := IF(@ima = 0, 'ALTER TABLE `test_primerci` ADD COLUMN `fajl_preuzet` datetime(6) DEFAULT NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'test_primerci' AND COLUMN_NAME = 'bez_pecata_dozvoljeno');
SET @sql := IF(@ima = 0, 'ALTER TABLE `test_primerci` ADD COLUMN `bez_pecata_dozvoljeno` bit(1) NOT NULL DEFAULT b''0''', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- ---------------------------------------------------------------- predati fajlovi, ocene po zahtevu, žalbe
CREATE TABLE IF NOT EXISTS `test_predati_fajlovi` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `primerak_id` bigint NOT NULL,
  `vrsta` varchar(10) NOT NULL,
  `naziv` varchar(200) NOT NULL,
  `velicina` bigint NOT NULL,
  `sha256` char(64) NOT NULL,
  `putanja` varchar(300) NOT NULL,
  `otpremljen` datetime(6) NOT NULL,
  `izmenjen_kod_studenta` datetime(6) DEFAULT NULL,
  `otpremio` varchar(10) NOT NULL,
  `pecat_stanje` varchar(12) DEFAULT NULL,
  `pecat_tudji` varchar(500) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_test_predati_fajlovi_primerak` (`primerak_id`, `vrsta`, `otpremljen`),
  CONSTRAINT `fk_test_predati_fajlovi_primerak` FOREIGN KEY (`primerak_id`) REFERENCES `test_primerci` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `test_primerak_zahtevi` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `primerak_id` bigint NOT NULL,
  `rb` int NOT NULL,
  `stanje` varchar(16) NOT NULL,
  `udeo` double DEFAULT NULL,
  `poeni` double DEFAULT NULL,
  `rucni_poeni` double DEFAULT NULL,
  `napomena` varchar(500) DEFAULT NULL,
  `nalaz` mediumtext,
  `fajl_id` bigint DEFAULT NULL,
  `ocenjeno` datetime(6) DEFAULT NULL,
  `verzija_provere` int NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_test_primerak_zahtevi` (`primerak_id`, `rb`),
  KEY `idx_test_primerak_zahtevi_fajl` (`fajl_id`),
  CONSTRAINT `fk_test_primerak_zahtevi_primerak` FOREIGN KEY (`primerak_id`) REFERENCES `test_primerci` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_test_primerak_zahtevi_fajl` FOREIGN KEY (`fajl_id`) REFERENCES `test_predati_fajlovi` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `test_zalbe` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `primerak_zahtev_id` bigint NOT NULL,
  `tekst` varchar(1000) NOT NULL,
  `podneta` datetime(6) NOT NULL,
  `stanje` varchar(12) NOT NULL,
  `odgovor` varchar(1000) DEFAULT NULL,
  `resena` datetime(6) DEFAULT NULL,
  `poeni_pre` double DEFAULT NULL,
  `poeni_posle` double DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_test_zalbe_zahtev` (`primerak_zahtev_id`),
  CONSTRAINT `fk_test_zalbe_zahtev` FOREIGN KEY (`primerak_zahtev_id`) REFERENCES `test_primerak_zahtevi` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
