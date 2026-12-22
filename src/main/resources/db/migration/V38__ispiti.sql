-- V38: zakazivanje ispita, smene i ulaz samo u svoju smenu (spec docs/superpowers/specs/2026-12-17-zakazivanje-ispita-design.md
-- u GFS-deploy, odeljak 9; plan i ugovor docs/superpowers/plans/2026-12-17-zakazivanje-ispita.md, odeljak 1).
-- Broj je privremen: sledeći slobodan na origin/staging (V37 = vokativ studenta); otvorene grane feature/word-test i feature/ucionica-racunari takođe
-- traže taj broj, pa onaj koji se spaja drugi pomera broj (scripts/provera-migracija.sh u CI-ju odbija dupli broj).
--
-- ispiti: jedno zakazano polaganje predmeta i grupe (naziv, datum koji može doći kasnije, mesto, napomena za studente, prijava
--   sa rokom); najavljen / raspored_objavljen / otkazan su trenuci (NULL = nije); seme iz Random beana (raspoređivanje).
-- ispit_testovi: testovi ispita (1-4, rb): tip testa, opcioni šablon online testa (SET NULL), opciono trajanje.
-- ispit_smene: smene ispita (1-6, rb): vreme početka, opcioni kapacitet, opciono mesto (NULL = mesto ispita).
-- ispit_studenti: spisak; smena_id NULL = još bez smene (SET NULL); izvor SPISAK | PRIJAVA | NASTAVNIK.
-- ispit_student_testovi: koje testove ispita student polaže.
-- ispit_zahtevi: zahtev za ulaz van svoje smene (CEKA | PUSTEN | ODBIJEN | ZATVOREN); smena_id = trenutna smena (prati je dok čeka),
--   smena_studenta_id = smena u kojoj je student tada bio raspoređen (NULL = nije bio na spisku ili bez smene).
-- testovi.ispit_smena_id / ispit_test_id: online test napravljen iz ispita (jedan po paru smena × test ispita).
-- prezentacije.ispit_tip_testa_id: priprema za ispit se studentu vidi tek kad je zakazan ispit sa testom tog tipa (T14).
-- podesavanja_studenta.push_ispiti: prekidač push-a za ispite (podrazumevano uključen).
--
-- Aditivno: nove tabele i nullable kolone (ili sa podrazumevanom vrednošću). Starija slika ih ne mapira (ddl-auto=validate
-- prolazi). Ali redove nove vrste obaveštenja starija slika ne čita (nepoznata enum konstanta, kao kod V27): pre rollback-a preko V38
--   delete from studentska_obavestenja where vrsta in ('ISPIT_NAJAVA', 'ISPIT_PROMENA', 'ISPIT_SMENA', 'ISPIT_OTKAZAN');
--   delete from obavestenja where vrsta = 'ULAZ_VAN_SMENE';
-- Idempotentno kao V2-V37: CREATE TABLE IF NOT EXISTS, kolone, ključevi i indeksi preko information_schema + PREPARE.

CREATE TABLE IF NOT EXISTS `ispiti` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `predmet_id` bigint NOT NULL,
  `grupa_id` bigint NOT NULL,
  `naziv` varchar(80) NOT NULL,
  `datum` date DEFAULT NULL,
  `mesto` varchar(80) DEFAULT NULL,
  `napomena` varchar(500) DEFAULT NULL,
  `prijava` bit(1) NOT NULL DEFAULT b'0',
  `rok_prijave` datetime(6) DEFAULT NULL,
  `najavljen` datetime(6) DEFAULT NULL,
  `raspored_objavljen` datetime(6) DEFAULT NULL,
  `otkazan` datetime(6) DEFAULT NULL,
  `seme` bigint NOT NULL,
  `kreirano` datetime(6) NOT NULL,
  `izmenjeno` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_ispiti_predmet` (`predmet_id`, `datum`),
  KEY `idx_ispiti_grupa` (`grupa_id`, `datum`),
  KEY `idx_ispiti_datum` (`datum`),
  CONSTRAINT `fk_ispiti_predmet` FOREIGN KEY (`predmet_id`) REFERENCES `predmeti` (`id`),
  CONSTRAINT `fk_ispiti_grupa` FOREIGN KEY (`grupa_id`) REFERENCES `grupe` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `ispit_testovi` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `ispit_id` bigint NOT NULL,
  `rb` int NOT NULL,
  `tip_testa_id` bigint NOT NULL,
  `sablon_id` bigint DEFAULT NULL,
  `trajanje_min` int DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ispit_testovi_rb` (`ispit_id`, `rb`),
  KEY `idx_ispit_testovi_tip` (`tip_testa_id`),
  KEY `idx_ispit_testovi_sablon` (`sablon_id`),
  CONSTRAINT `fk_ispit_testovi_ispit` FOREIGN KEY (`ispit_id`) REFERENCES `ispiti` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_ispit_testovi_tip` FOREIGN KEY (`tip_testa_id`) REFERENCES `tipovi_testa` (`id`),
  CONSTRAINT `fk_ispit_testovi_sablon` FOREIGN KEY (`sablon_id`) REFERENCES `sabloni_testa` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `ispit_smene` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `ispit_id` bigint NOT NULL,
  `rb` int NOT NULL,
  `pocetak` time NOT NULL,
  `kapacitet` int DEFAULT NULL,
  `mesto` varchar(80) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ispit_smene_rb` (`ispit_id`, `rb`),
  CONSTRAINT `fk_ispit_smene_ispit` FOREIGN KEY (`ispit_id`) REFERENCES `ispiti` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `ispit_studenti` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `ispit_id` bigint NOT NULL,
  `student_id` bigint NOT NULL,
  `smena_id` bigint DEFAULT NULL,
  `izvor` varchar(20) NOT NULL,
  `prijavljen` datetime(6) DEFAULT NULL,
  `kreirano` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ispit_studenti` (`ispit_id`, `student_id`),
  KEY `idx_ispit_studenti_student` (`student_id`),
  KEY `idx_ispit_studenti_smena` (`smena_id`),
  CONSTRAINT `fk_ispit_studenti_ispit` FOREIGN KEY (`ispit_id`) REFERENCES `ispiti` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_ispit_studenti_student` FOREIGN KEY (`student_id`) REFERENCES `studenti` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_ispit_studenti_smena` FOREIGN KEY (`smena_id`) REFERENCES `ispit_smene` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `ispit_student_testovi` (
  `ispit_student_id` bigint NOT NULL,
  `ispit_test_id` bigint NOT NULL,
  PRIMARY KEY (`ispit_student_id`, `ispit_test_id`),
  KEY `idx_ispit_student_testovi_test` (`ispit_test_id`),
  CONSTRAINT `fk_ispit_student_testovi_student` FOREIGN KEY (`ispit_student_id`) REFERENCES `ispit_studenti` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_ispit_student_testovi_test` FOREIGN KEY (`ispit_test_id`) REFERENCES `ispit_testovi` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `ispit_zahtevi` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `ispit_id` bigint NOT NULL,
  `student_id` bigint NOT NULL,
  `smena_id` bigint NOT NULL,
  `smena_studenta_id` bigint DEFAULT NULL,
  `stanje` varchar(20) NOT NULL,
  `kreirano` datetime(6) NOT NULL,
  `resen` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_ispit_zahtevi_ispit` (`ispit_id`, `student_id`, `kreirano`),
  KEY `idx_ispit_zahtevi_stanje` (`stanje`, `kreirano`),
  KEY `idx_ispit_zahtevi_student` (`student_id`),
  KEY `idx_ispit_zahtevi_smena` (`smena_id`),
  KEY `idx_ispit_zahtevi_smena_studenta` (`smena_studenta_id`),
  CONSTRAINT `fk_ispit_zahtevi_ispit` FOREIGN KEY (`ispit_id`) REFERENCES `ispiti` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_ispit_zahtevi_student` FOREIGN KEY (`student_id`) REFERENCES `studenti` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_ispit_zahtevi_smena` FOREIGN KEY (`smena_id`) REFERENCES `ispit_smene` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_ispit_zahtevi_smena_studenta` FOREIGN KEY (`smena_studenta_id`) REFERENCES `ispit_smene` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------- testovi: ispit_smena_id, ispit_test_id
SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'testovi' AND COLUMN_NAME = 'ispit_smena_id');
SET @sql := IF(@ima = 0, 'ALTER TABLE `testovi` ADD COLUMN `ispit_smena_id` bigint DEFAULT NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'testovi' AND COLUMN_NAME = 'ispit_test_id');
SET @sql := IF(@ima = 0, 'ALTER TABLE `testovi` ADD COLUMN `ispit_test_id` bigint DEFAULT NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @ima := (SELECT COUNT(*) FROM information_schema.STATISTICS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'testovi' AND INDEX_NAME = 'uk_testovi_ispit');
SET @sql := IF(@ima = 0, 'ALTER TABLE `testovi` ADD UNIQUE KEY `uk_testovi_ispit` (`ispit_smena_id`, `ispit_test_id`)', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @ima := (SELECT COUNT(*) FROM information_schema.STATISTICS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'testovi' AND INDEX_NAME = 'idx_testovi_ispit_test');
SET @sql := IF(@ima = 0, 'ALTER TABLE `testovi` ADD KEY `idx_testovi_ispit_test` (`ispit_test_id`)', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @ima := (SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'testovi' AND CONSTRAINT_NAME = 'fk_testovi_ispit_smena');
SET @sql := IF(@ima = 0, 'ALTER TABLE `testovi` ADD CONSTRAINT `fk_testovi_ispit_smena` FOREIGN KEY (`ispit_smena_id`) REFERENCES `ispit_smene` (`id`) ON DELETE SET NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @ima := (SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'testovi' AND CONSTRAINT_NAME = 'fk_testovi_ispit_test');
SET @sql := IF(@ima = 0, 'ALTER TABLE `testovi` ADD CONSTRAINT `fk_testovi_ispit_test` FOREIGN KEY (`ispit_test_id`) REFERENCES `ispit_testovi` (`id`) ON DELETE SET NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- ---------------------------------------------------------------- prezentacije: ispit_tip_testa_id
SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'prezentacije' AND COLUMN_NAME = 'ispit_tip_testa_id');
SET @sql := IF(@ima = 0, 'ALTER TABLE `prezentacije` ADD COLUMN `ispit_tip_testa_id` bigint DEFAULT NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @ima := (SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'prezentacije' AND CONSTRAINT_NAME = 'fk_prezentacije_ispit_tip');
SET @sql := IF(@ima = 0, 'ALTER TABLE `prezentacije` ADD CONSTRAINT `fk_prezentacije_ispit_tip` FOREIGN KEY (`ispit_tip_testa_id`) REFERENCES `tipovi_testa` (`id`) ON DELETE SET NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- ---------------------------------------------------------------- podesavanja_studenta: push_ispiti
SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'podesavanja_studenta' AND COLUMN_NAME = 'push_ispiti');
SET @sql := IF(@ima = 0, 'ALTER TABLE `podesavanja_studenta` ADD COLUMN `push_ispiti` bit(1) NOT NULL DEFAULT b''1''', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
