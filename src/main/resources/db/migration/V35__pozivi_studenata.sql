-- V35: pozivi studenata, mejl dobrodošlice (spec docs/superpowers/specs/2026-12-16-mejl-dobrodoslice-design.md u GFS-deploy).
-- Broj je privremen do spajanja u staging: grana feature/ucionica-racunari (T20) nosi V34__ucionice.sql koji ide na V35 ako
-- stigne prvi; tada ova dobija sledeći slobodan broj (proveriti origin/staging i scripts/provera-migracija.sh).
--
-- pozivi_studenata: jednokratan link iz mejla dobrodošlice koji prijavi uređaj studenta (kao kod sa mejla). U bazi je samo
--   SHA-256 tokena (token_hes, hex, jedinstven), nikad token; rok 7 dana; iskoriscen ili ponisten != null = više ne važi.
--   Nov poziv istog studenta poništava ranije aktivne. Brisanje studenta briše i njegove pozive (ON DELETE CASCADE).
--
-- Aditivno: nova tabela. Starija slika je ne mapira (ddl-auto=validate ignoriše višak tabela) i radi kao pre; vraćanje
-- unazad ne traži rad na bazi. Idempotentno kao V2-V34 (CREATE TABLE IF NOT EXISTS).

CREATE TABLE IF NOT EXISTS `pozivi_studenata` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `student_id` bigint NOT NULL,
  `token_hes` char(64) NOT NULL,
  `kreiran` datetime(3) NOT NULL,
  `istice` datetime(3) NOT NULL,
  `iskoriscen` datetime(3) DEFAULT NULL,
  `ponisten` datetime(3) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pozivi_studenata_token_hes` (`token_hes`),
  KEY `idx_pozivi_studenata_student` (`student_id`, `istice`),
  KEY `idx_pozivi_studenata_istice` (`istice`),
  CONSTRAINT `fk_pozivi_studenata_student` FOREIGN KEY (`student_id`) REFERENCES `studenti` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
