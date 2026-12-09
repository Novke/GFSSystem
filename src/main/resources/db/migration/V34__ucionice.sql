-- V34: učionice, zajednički raspored mesta po smeni i računari koji pamte mesto (paket A, plan T20; spec
-- docs/superpowers/specs/2026-12-09-ucionica-racunari-design.md u GFS-deploy, odeljak 4). Broj V34 pripada paketu A; paket B
-- (prijava na računaru) nema migraciju, a ako mu ipak zatreba, uzima sledeći slobodan broj posle A.
--
-- ucionice: naziv (jedinstven u kolaciji utf8mb4_0900_ai_ci: "glavna ucionica" = "Glavna učionica") i veličina (redovi = klupe,
--   kolone = računara u redu, 1-10 proverava servis; int, ne tinyint, zbog entiteta Ucionica i ddl-auto=validate). "Glavna
--   učionica" je ona sa najmanjim id-jem; posadi se samo kad je tabela prazna (prazna baza, reset staging baze iz dump-a šeme).
-- racunari: računar (oznaka gfs_uredjaj, u bazi samo SHA-256) postoji samo dok ima naučeno mesto; jedan računar po mestu učionice.
-- mesta_na_testu: mesto primerka, jedinstveno po smeni (= po testu dok test ima jednu smenu); postavio NASTAVNIK | RACUNAR.
-- studentski_uredjaji + oznaka_racunara_hes: veza RACUNAR uređaja (sesije) sa računarom; piše se samo JDBC-om (entitet
--   StudentskiUredjaj je ne mapira i, kao @DynamicUpdate, nikad je ne prepisuje).
-- racunari i mesta_na_testu nemaju entitet (samo JDBC), pa ih Hibernate ne validira.
--
-- Aditivno: nove tabele i jedna nullable kolona. Starija slika ih ne mapira (validate ignoriše višak), nema novih enum
-- vrednosti, pa vraćanje preko V34 ne traži rad u bazi.
-- Idempotentno kao V2-V33 (CREATE TABLE IF NOT EXISTS, INSERT ... WHERE NOT EXISTS, kolona kroz information_schema + PREPARE).

-- ---------------------------------------------------------------- ucionice
CREATE TABLE IF NOT EXISTS `ucionice` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `naziv` varchar(60) NOT NULL,
  `redovi` int NOT NULL,
  `kolone` int NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ucionice_naziv` (`naziv`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO `ucionice` (`naziv`, `redovi`, `kolone`)
SELECT 'Glavna učionica', 5, 3 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `ucionice`);

-- ---------------------------------------------------------------- racunari
-- računar postoji samo sa naučenim mestom; jedan računar po mestu učionice
CREATE TABLE IF NOT EXISTS `racunari` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `oznaka_hes` char(64) NOT NULL,            -- SHA-256 kolačića gfs_uredjaj (TokenHash)
  `ucionica_id` bigint NOT NULL,
  `red` int NOT NULL,
  `kolona` int NOT NULL,
  `opis` varchar(120) DEFAULT NULL,           -- „Chrome na Windowsu“ (OpisUredjaja), iz RACUNAR uređaja pri učenju
  `naucio` datetime(6) NOT NULL,
  `poslednji_put` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_racunari_oznaka` (`oznaka_hes`),
  UNIQUE KEY `uk_racunari_mesto` (`ucionica_id`, `red`, `kolona`),
  KEY `idx_racunari_poslednji_put` (`poslednji_put`),
  CONSTRAINT `fk_racunari_ucionica` FOREIGN KEY (`ucionica_id`) REFERENCES `ucionice` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------- mesta_na_testu
-- mesto primerka; jedinstveno po smeni (= po testu dok test ima jednu smenu)
CREATE TABLE IF NOT EXISTS `mesta_na_testu` (
  `primerak_id` bigint NOT NULL,
  `smena_id` bigint NOT NULL,
  `ucionica_id` bigint NOT NULL,
  `red` int NOT NULL,
  `kolona` int NOT NULL,
  `postavio` varchar(20) NOT NULL,            -- NASTAVNIK | RACUNAR
  `postavljeno` datetime(6) NOT NULL,
  PRIMARY KEY (`primerak_id`),
  UNIQUE KEY `uk_mesta_na_testu_mesto` (`smena_id`, `ucionica_id`, `red`, `kolona`),
  KEY `idx_mesta_na_testu_ucionica` (`ucionica_id`),
  CONSTRAINT `fk_mesta_na_testu_primerak` FOREIGN KEY (`primerak_id`) REFERENCES `test_primerci` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_mesta_na_testu_smena` FOREIGN KEY (`smena_id`) REFERENCES `test_smene` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_mesta_na_testu_ucionica` FOREIGN KEY (`ucionica_id`) REFERENCES `ucionice` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------- studentski_uredjaji: oznaka računara
-- veza RACUNAR uređaja (sesije) sa računarom: SHA-256 kolačića gfs_uredjaj (TokenHash) pri prijavi računara
SET @ima := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'studentski_uredjaji' AND COLUMN_NAME = 'oznaka_racunara_hes');
SET @sql := IF(@ima = 0, 'ALTER TABLE `studentski_uredjaji` ADD COLUMN `oznaka_racunara_hes` char(64) DEFAULT NULL', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
