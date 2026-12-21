# Banka zadataka — stablo, varijante, prilozi i šema polja
Pročitaj kad: menjaš grupe zadataka (`grupe_zadataka`), varijante, priloge, JSON šemu `polja`, `BankaPP` ili `OcenaPolja`.

## Banka zadataka (faza 1)

Per-subject bank of tasks for lectures and tests: a tree of groups, variants of a task (LaTeX text and solution rendered to SVG
for the phone) and the schema of the answers the student types. Phase 1 is the bank itself (REST); phase 2 is the Zadatak slide
(see `docs/agenti/uzivo-zadatak-i-bodovanje.md`). `koriscenoNaCasu` (variant and group) is true when a variant has a row in `zadatak_dodele` or is in
a round snapshot (drawn, not yet assigned): such a variant or group is not deleted (409 `Korišćeno na času; arhiviraj.`). The SVGs of a
variant with `ikadOdobrena` are never deleted, neither on a new render nor on deletion: round snapshots keep them by UUID (orphan
`RENDER_SVG` rows are accepted). Candidates of a node: `KandidatiZadatka`. Spec and plan:
`docs/superpowers/specs/2026-10-17-banka-zadataka-design.md` and `.../plans/2026-10-17-banka-zadataka.md` in the wrapper repo.

- **Packages:** `entity|repository|dto|rest/banka/` (`GrupaZadataka`, `Varijanta`, `VarijantaPrilog`; `GrupaZadatakaRest`, `VarijantaRest`,
  `PrilogRest`, `PreambulaRest`, `RenderujSveRest`, `BankaPretragaRest`), `service/banka/` (below), `validation/BankaPP`, and the render container
  `latex-render/` at the repo root. `Polje`, `TipPolja`, `OdgovorPolja` live in `dto/banka` (`OdstupanjeTip` is reused from `entity/uzivo`).
  Service classes: `GrupaZadatakaService` (tree), `VarijantaService` (variants, statuses, render flow, attachments, whole-bank render),
  `LatexPreambulaService`, `BankaPretragaService`, and the pure helpers `PoljaJson`, `OcenaPolja`, `LatexDokument`, `LatexPravila`,
  `LatexGreska`, `RenderVarijante` (+ the HTTP client `LatexRender`, `RenderNedostupan`).
- **Tree (`grupe_zadataka`):** one tree per subject **and** `Namena` (`PREDAVANJE` | `TEST`); the root chooses the `namena`, subgroups inherit
  subject and `namena` from the parent (a move stays inside the same subject and `namena`). Depth <= 6 (root = 1), name unique among siblings
  (trim, case-insensitive), `rb` of siblings is 1..n (renumbered on delete, move, reorder). A node is **either a leaf (has variants) or an
  inner node (has subgroups)**: a subgroup under a group with variants and a variant in a group with subgroups are both 409. `tezina` 1-5 is
  `null` for inner nodes and **required for a leaf with variants** (400 on `PUT /banka/grupe/{id}` of a group that has variants, 409 when creating
  a variant in a group without it). A group is deleted only when it has no subgroups (409) and was never used on a lecture (409, phase 2);
  its variants (with attachment rows) and render SVGs go with it, the attachment media stay. `GET /banka/stablo?predmetId&namena` returns the
  whole tree in two queries (`GrupaCvor`: `list`, `brojVarijanti`, `brojAktivnih`, `brojNacrta`, `brojGresaka`; an inner node = sum of its subtree).
- **Variant (`varijante`):** `tekst` (required, <= 20 000 chars) and `resenje` (optional, <= 20 000) are LaTeX **bodies** (no `\documentclass`,
  `\usepackage`, `\begin{document}`), `naziv` <= 120, `odgovori` (JSON, see below), `izvor` `RUCNO` (default) | `CLAUDE` (only at creation),
  `rb` at the end of the group. Status `NACRT` -> `AKTIVNA` (`POST .../odobri`: needs `renderStatus == OK`, else 409 `Varijanta se odobrava tek
  kad je render uspeo.`, and answers complete against the current schema, else 400; also works from `ARHIVIRANA`), `arhiviraj`, `vratiUNacrt`.
  New and duplicated variants are always `NACRT` (a duplicate gets its own render, SVG media belong to one variant). Saving one variant
  (`kreiraj`, `izmeni`, `render`, `dupliraj`) keeps an `AKTIVNA` variant active only if the render succeeds; a failed render drops it to `NACRT`.
  `renderuj-sve` never changes the status: after a bad preamble an `AKTIVNA` variant can be `GRESKA` and keeps showing its last good SVG pair.
  Deleting a variant removes its attachments (media of attachments stay, a duplicate shares them) and its SVG media.
- **Attachments (`varijanta_prilozi`):** <= 10 per variant, `ime` `^[a-z0-9_-]{1,60}$` (the name LaTeX uses: `\includegraphics{ime}`), unique in
  the variant, **`dokument` is reserved** (the render service writes `dokument.tex/.pdf/.log`), the medium must exist and be an attachment
  uploaded through `POST /banka/prilozi` (`PRILOG_SLIKA` PNG/JPEG or `PRILOG_PDF`); a slide image (`SLIKA`, public), GIF, WebP and render SVG are 400
  `Medij nije prilog zadatka.`. All attachments together, as base64 (4/3 of the size) plus text and solution, must stay under 40 MB (the container
  takes a 60 MB body), i.e. about 30 MB of files, else 400 `Prilozi su preveliki za render (ukupno najviše oko 30 MB fajlova).`. `PUT` replaces the whole list (an
  existing name just changes its medium).
- **JSON schema of `polja` (`grupe_zadataka.polja`, text column, `[]` = work on paper)** is a list of `Polje {kljuc, oznaka, tip, odstupanje,
  odstupanjeTip, jedinica, zanemariVelicinu, zanemariRazmake, opcije[{id, tekst}]}`; <= 10 fields, `kljuc` `^[a-z][a-z0-9]{0,9}$` and unique,
  `oznaka` 1-200 chars (a plain description, e.g. `Dekadna vrednost`; a list letter `a)` only when the task text itself has parts with
  those letters, never on a one-field schema: the projector and the overview hide the label of a single field, the phone strips a
  leading `a) ` there; the MCP guide `vodic-banka.md` teaches the same, `VodicTest.vodicBankaUciOznakeBezSlova`), `tip` one of `BROJ` | `TEKST` | `JEDAN_TACAN` | `VISE_TACNIH`. `BROJ`: `odstupanje` >= 0 (default 0)
  with `odstupanjeTip` `APSOLUTNO` (default) | `PROCENAT`, `jedinica` <= 30. `TEKST`: `zanemariVelicinu` and `zanemariRazmake` (default `true`),
  `zanemariVodeceNule` (last component of `Polje`, default off; stored only when `true`, so an existing schema column stays the same):
  `01111111` = `1111111` (`OcenaPolja.bezVodecihNula`: zeros at the start, after an optional sign, followed by a letter or digit, so
  `0.101` stays). Only where a leading zero does not change the result (sums, differences, conversions in a base); never for a
  fixed-width representation (complement, 8 bits), where `00000101` is not `101`. It is part of the round snapshot like every
  schema property, so a round graded before it keeps its result until it is regraded.
  `JEDAN_TACAN`/`VISE_TACNIH`: 2-6 `opcije`, text 1-200 (may hold `$formula$`); the option `id` is stable inside the group and an option
  without an id gets the next one above the largest id given in the request **and** the largest stored for the same key (`PUT` of a group,
  under the lock: `BankaPP.normalizujPolja(polja, sacuvana)`), so a client that omits ids (MCP) never gets the id of an option removed in the same
  `PUT`, and an answer that pointed at it is dropped instead of moving to the new option. **Contract for clients (front, MCP agent): a `PUT` of a
  group must echo the `id` of every existing option it keeps.** An option sent without `id` is a NEW option (fresh id above the stored maximum),
  and the old option it may look like is removed together with every answer that pointed at it; `AKTIVNA` variants that lose an answer drop to
  `NACRT` (see "Schema change" below). Renaming an option = same `id`, new `tekst`. A deleted id is not remembered beyond the stored schema: a
  later `PUT` can reuse an id that no option and no answer of the group refers to any more (the removal already cleared those answers). Whole column <= 65 535 bytes
  (400 `Šema polja je prevelika.`; `odgovori` the same, `Odgovori su preveliki.`).
  **`odgovori` (`varijante.odgovori`, `{}` for a paper group)** is an object `kljuc -> OdgovorPolja {broj | prihvatljivi | tacna | tacne}` with
  exactly the property of the field type: `BROJ` `broj` (finite), `TEKST` `prihvatljivi` (1-10 strings, 1-200 chars), `JEDAN_TACAN` `tacna` (an option
  id), `VISE_TACNIH` `tacne` (non-empty set of option ids). Every key of the schema must be answered and no other key is allowed (400).
  `PoljaJson` reads both **strictly** (own Jackson mapper like `PlatnoJson`: unknown property, `null` element or value, wrong type, duplicate key,
  trailing tokens, number-for-string are 400 `Neispravan format podataka.`; the `@JsonDeserialize` on `GrupaCmd.polja` and `VarijantaCmd.odgovori`
  applies it to requests) and the stored columns **leniently** (unknown properties tolerated after a rollback). `BankaPP` holds all the rules
  (use `proveriPolja(normalizujPolja(polja))`, lengths in code points). `OcenaPolja.tacno(polje, ocekivano, dato)` scores one field (pure, never
  throws): `BROJ` with `Normalizacija.broj` (comma or dot) within the absolute/percent tolerance, `TEKST` through `Normalizacija.tekst`
  (case, Cyrillic to Latin, diacritics, spaces), `JEDAN_TACAN` by id, `VISE_TACNIH` as a set; a task is correct when all its fields are (the caller
  combines them; phase 2 uses it, phase 1 only ships it).
- **Schema change (`PUT /banka/grupe/{id}` with `polja`)**, under the locks, adjusts the group's variants: changing the **type** of an existing
  key is 409 while the group has an `AKTIVNA` variant (nothing is written); otherwise each variant keeps only the answers that are still valid
  for the new field (`BankaPP.proveriOdgovore` per field): a removed field, a changed type and a removed correct option delete the value (in every
  variant, also `ARHIVIRANA`); an `AKTIVNA` variant missing a value afterwards (e.g. an added field) becomes `NACRT`; `NACRT` and `ARHIVIRANA`
  keep their status (an archived variant is never pulled back); the render is untouched. **`polja: null` (or absent) = schema and answers unchanged,
  `[]` clears the schema** (the front does GET then PUT of the whole body, also for a rename). `PUT` of a group with variants needs `tezina`.
