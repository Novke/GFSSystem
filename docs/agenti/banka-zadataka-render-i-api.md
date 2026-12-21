# Banka zadataka — LaTeX render, mediji, brave i API
Pročitaj kad: radiš na LaTeX renderu (`LatexDokument`, preambula, `LatexPravila`), `renderuj-sve`/`render-proba`, vrstama medija, redosledu brava, `/banka` REST-u ili `latex-render/` kontejneru.

- **Render flow.** A variant's text and solution are two standalone documents: `LatexDokument.zaTelefon(preambula, telo)` =
  `\documentclass[preview,border=6pt,varwidth=84mm,11pt]{standalone}` + preamble + `\begin{document}` + body + `\end{document}` (84 mm = phone width;
  CRLF/CR become LF; `pomakLinija` converts a line of the document to a line of the teacher's text). The **default preamble**
  (`PODRAZUMEVANA_PREAMBULA`: T1/utf8, amsmath/amssymb, tikz with `automata,positioning,arrows.meta`, graphicx, booktabs, enumitem) is replaced
  per subject by `predmeti.latex_preambula` (`GET|PUT /predmeti/{id}/latex-preambula`, body `{preambula}`; empty/`null` and a text equal to the
  default (also with CRLF) = default, stored as `null`; <= 50 000 chars; `LatexPreambulaService`). A new non-default value is first **test-rendered**
  (`RenderVarijante.proveriPreambulu`: the phone document with the new preamble and the body `Proba preambule.`, outside any transaction and lock):
  a compile error is 400 `Preambula se ne kompajlira (linija N): <poruka>` (N = line in the preamble; without `(linija N)` when the error is not in
  the preamble), a renderer that is down 503, and nothing is saved in either case; going back to the default is not rendered. A **changed** value
  then runs `VarijantaRepository.ponistiHashPredmeta` (bulk `render_hash = null` for the whole bank of the subject) in the same short write
  transaction, the same value touches nothing. `LatexPravila` is the **deny-list** (`\write18`, `\input@path`, `\input`,
  `\include`, `\openin/out`, `\read`, `\write`, `\immediate`, `\csname`, `\directlua`, `\InputIfFileExists`, `\@input`, `\lstinputlisting`,
  `\verbatiminput`, `\includepdf`, `\includepdfmerge`, `\includegraphics` with anything but a bare attachment name, `file:` URLs, `^^`; body-only: `\usepackage`,
  `\RequirePackage`, `\documentclass`, `\begin/\end{document}`, `\catcode`; the preamble may load packages): **only early help with a clear message**
  (400 `Komanda \x nije dozvoljena.`, checked for text and solution before any call), the security boundary is the container (below).
  `RenderVarijante.renderuj` renders the text, then the solution (only when not blank), each to its own SVG (`format svg`, attachments loaded once and
  sent as `{ime, ekstenzija, sadrzaj base64}`); an error in either part makes the whole render fail with that part and the line relative to it
  (a failed solution still returns the task SVG, which `render-proba` shows; a saved variant does not store it and keeps its last good pair).
  **`render_hash`** = SHA-256 hex over `RenderVarijante.RENDER_VERZIJA` (bump it whenever `LatexDokument.OMOT` or anything else that changes the
  output for the same input changes, so every hash goes stale and `renderuj-sve` re-renders), the preamble actually used (`LatexDokument.preambulaIli`),
  text, solution (`null` = empty) and the attachments sorted by name as `ime:medijId`, joined with `\u0000`; the **cache** rule: same hash as the variant's *own* last render and `OK`
  = no render. `render_status` `CEKA` | `OK` | `GRESKA`; on `GRESKA` the old SVG stays and `render_greska` holds `<deo>:<linija>: <poruka>`
  (`deo` `tekst`|`resenje`, line may be empty, e.g. `resenje:12: Undefined control sequence.`; without a part just the message; message from the
  `dokument.tex:N:` log line via `LatexGreska.izLoga`, else the service's own, else a generic one; a 4xx of the service is a generic message and
  the body goes to the log). Success saves new `RENDER_SVG` media (`zadatak-<id>.svg`, `resenje-<id>.svg`) and only then deletes the old ones
  (their files after commit; a failed commit leaves the variant on the old SVG with its file and removes the new files).
  `LatexRender` is the HTTP client of the container (`gfs.latex.url` = env `GFS_LATEX_URL`, default `http://localhost:8800` for dev; in compose
  `http://latex:8800`; `gfs.latex.timeout-sekunde` 30, the service gets 10 s less, at least 10; HTTP/1.1; no `RestClient.Builder` bean on purpose).
  A failed compilation is **state, not an exception** (`ok=false` -> `GRESKA`); a service that is down, 5xx or answers without content is
  `RenderNedostupan` (503 `Render servis nije dostupan.`) and **aborts the whole request, nothing is written** (the front keeps the input and retries).
- **Render happens before the locks.** Writes (`kreiraj`, `izmeni`, `dupliraj`, `render`) are three steps: (1) check the command and read what is
  rendered in a short read-only transaction, no lock; (2) render outside any transaction (up to 2 x 30 s); (3) a short write transaction under
  the locks that re-checks the group/answer rules and the hash of the locked content with the *current* preamble, writes `render_hash` of what was
  really rendered and swaps the SVG media. If the input changed between (1) and (3) (preamble, concurrent write) the write renders again under the lock
  (rare). Those methods are `@Transactional(propagation = NOT_SUPPORTED)` and open the short transactions through `TransactionTemplate`
  (`citaj`, `pisi`: READ COMMITTED, `em.clear()` first because open-in-view keeps one `EntityManager` per HTTP request); the annotation-driven
  `obrisi/odobri/arhiviraj/vratiUNacrt` do not clear it. Front nginx needs `proxy_read_timeout 120s` for `/api/` (render 2 x 30 s plus upload exceed 60 s;
  create/duplicate are not idempotent, so a 504 plus retry would duplicate).
- **`POST /banka/predmeti/{id}/renderuj-sve`** (after a preamble change): synchronous, one call is one step. `VarijantaService.renderujSve` picks
  the candidates (the stale ones: hash differs or render `CEKA`; **only when there is none**, those whose last render of the same content failed,
  so the multi-call flow after a preamble change renders and counts each failure once, while a manual call with nothing stale retries them), renders at most
  **200** per call and starts no new one after **40 s** (`Clock`); each variant is its own read, render (no lock) and short write transaction
  (writes only if the locked content still has the rendered hash and nobody refreshed it meanwhile). A failed render writes only `GRESKA` and
  the message: **no status change** (one typo in the preamble fails every variant; the active ones keep their last good SVG). Response
  `{renderovano, neuspelo, preostalo}`: `renderovano` counts successful renders, `neuspelo` the `GRESKA` written in this call, `preostalo` only
  stale variants not reached, so the front calls until `preostalo == 0` and always stops. **One call per subject at a time** (in-memory try-lock
  per `predmetId`, one backend, released in `finally`): a second one is 409 `Render cele banke za ovaj predmet je već u toku.`. Candidates come from one
  fetch-join query (`svePredmeta`: group with ancestors and subject, SVG media, attachments with media). A **bad variant** (a `SystemException`
  that is not 503, e.g. an attachment without a file or a command the deny-list forbade meanwhile, or any other `RuntimeException`) is marked
  `GRESKA` with its message (or `Render nije uspeo.`) and the loop goes on; the mark is skipped if the
  locked variant already has the same hash and `OK`. **Infrastructure errors abort the loop and mark nothing**: `RenderNedostupan` (503),
  `DataAccessException`, `PersistenceException`, `TransactionException`, `UncheckedIOException` (e.g. a full disk while writing an SVG must not
  mark the whole bank as failed); what was already written stays.
- **`POST /banka/render-proba`** (`{predmetId, tekst, resenje, prilozi}`): the editor's preview and Claude's check, nothing saved; same rules as a
  write, the subject's preamble, `{ok, svg, resenjeSvg, greska, deo}` with the SVG as text; when only the solution failed it is `ok=false`,
  `deo=resenje` **with** the task `svg`. At most **3 at once per backend** (`Semaphore`, not waiting), the fourth gets 429 `Previše proba u isto
  vreme.` (the container compiles at most 4 at once, so one slot stays free for saves).
- **Media kinds (`mediji.vrsta`, V11, default `SLIKA`, `varchar(20)`):** `SLIKA` (slides, questions via `POST /mediji`: PNG/JPEG/GIF/WebP),
  `PRILOG_SLIKA` and `PRILOG_PDF` (**only** through `POST /banka/prilozi`, multipart `fajl`, PNG/JPEG resp. PDF by magic bytes, <= 10 MB; `POST /mediji`
  still refuses a PDF) and `RENDER_SVG` (written by the server only, `MedijService.sacuvajRender`). The render reads attachments by id whatever the
  kind (only `PRILOG_*` can get there). `GET /public/mediji/{uuid}` (`PublicMedijRest`) is **fail-closed**: a `switch` on `vrsta` serves `SLIKA` as
  before and `RENDER_SVG` with `Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; img-src data:` (`data:` images, i.e. raster
  attachments embedded in the SVG, render when the SVG is opened top-level; they cannot run scripts) plus `nosniff`, long cache; any other value
  (`PRILOG_SLIKA`, `PRILOG_PDF`, future kinds) is 404 `Slika nije pronađena.`, the same answer as for an unknown id: attachments are never public
  (an attachment of the solution can show the answer). Slide and question images accept only `SLIKA` (see Media in `docs/agenti/uzivo.md`).
- **Lock order (invariant, extends the Uživo one):** **subject row -> group row(s) -> variant row**. `GrupaZadatakaService` takes the subject
  (`PredmetRepository.findByIdForUpdate`) first for every tree change (siblings, `rb`, depth, move are serialised per subject; only the holder of the
  subject row ever holds several group rows) and a group row when the group gets a child, changes or is deleted. `VarijantaService` locks the
  group row (`GrupaZadatakaRepository.findByIdForUpdate`), then the variant row, holds **at most one group, never locks the subject after a group
  and never writes `grupe_zadataka` columns** (not even `izmenjeno`), so the leaf/inner rule and the answers-vs-schema check cannot race with a tree
  change. `LatexPreambulaService.postavi` renders before any lock, then in its write transaction takes the subject row and runs the bulk
  `ponistiHashPredmeta` (`update varijante v join grupe_zadataka g ... where g.predmet_id = ?`), which X-locks the subject's variant rows and reads
  the group rows through the secondary index `idx_grupe_zadataka_stablo` (shared locks on that index, which do not conflict with the X lock
  `findByIdForUpdate` takes on a group's primary key; checked on MySQL 8.0). No cycle: `GrupaZadatakaService` takes the subject row before anything
  else (so it waits holding nothing), and a `VarijantaService` transaction holds at most one group and one variant and never waits for anything
  the preamble transaction holds except that variant. If the bulk update ever reads group rows by primary key (a plan change) or `VarijantaService`
  starts writing group columns, lock the subject's group rows first. Hibernate does not refresh an entity read before a
  lock, so only scalar ids are read before locking (`findPredmetId`, `findGrupaId`) and `VarijantaService` clears the persistence context at the
  start of each of its own transactions. Writes run in READ COMMITTED like the rest.
- **REST surface, all behind basic-auth and none under `/public`** (the staging regex opens `api/public/` automatically): under `/banka`:
  `GET /stablo`, `POST /grupe`, `GET|PUT|DELETE /grupe/{id}`, `POST /grupe/{id}/premesti` (`{roditeljId, rb}`), `PUT /grupe/redosled?predmetId&namena[&roditeljId]`
  (`{ids}` = all children, else 400), `GET|POST /grupe/{id}/varijante`, `GET|PUT|DELETE /varijante/{id}`, `POST /varijante/{id}/{odobri|arhiviraj|vrati-u-nacrt|render|dupliraj}`,
  `POST /render-proba`, `POST /prilozi`, `POST /predmeti/{id}/renderuj-sve`, `GET /pretraga` (variants across the bank: `predmetId`, `namena`, `status`,
  `q` of at least 2 chars in name/text/group name else 400, paging 25/100, `sort` `izmenjeno` (default desc) or `naziv`, each row carries the group path);
  and `GET|PUT /predmeti/{id}/latex-preambula` (the `preambula` key is required, an unknown key is 400, so `{}` cannot wipe it).
  Group/variant DTOs: `GrupaCmd`/`GrupaDetails`/`GrupaCvor`, `VarijantaCmd`/`VarijantaInfo`/`VarijantaDetails` (carries `renderStatus`,
  `renderGreska` + `renderDeo`, `svgId`, `resenjeSvgId`, attachments). `svgId`/`resenjeSvgId` are media ids shown through
  `GET /api/public/mediji/{id}` (an unguessable UUID, like slide images), so a rendered solution is public to whoever has the id. Errors are
  `SystemException`s with Serbian messages.
- **`latex-render/` (the render container `gfs-latex`, spec 3.1):** Debian bookworm-slim + TeX Live + poppler, `server.py` is Python 3 stdlib (no pip,
  no secrets, public repo). `POST /render {format svg|pdf, tex, prilozi, timeoutSekunde}` -> `{ok, svg|pdf, greska{linija, poruka}, log}`, `GET /zdravlje`.
  `pdflatex -no-shell-escape` with `openin_any=p openout_any=p`, `prlimit`, at most 4 compilations at once, `pdftocairo -svg`. Env (all validated, exit 2
  when out of range): `RENDER_PORT` 8800, `RENDER_MAX_TIMEOUT` 60, `RENDER_MAX_OUTPUT` 5 MB, `RENDER_MAX_BODY` 60 MB. **The container is the security
  boundary**, the deploy wrapper runs it with an `internal` network (no internet), `read_only`, `tmpfs /tmp`, `cap_drop ALL`, `no-new-privileges`,
  memory/CPU/pids limits, no volumes, no env file, no host ports. CI runs `bash latex-render/test/smoke.sh` (builds the image and checks API, isolation and
  limits) after `docker build -t gfs-backend-ci .` (the build is about 3 minutes longer for the TeX Live image). Everything about the service, API errors and
  the isolation: `latex-render/README.md`. Locally: `bash latex-render/test/smoke.sh`.
- **Tests:** unit tests need nothing (`LatexDokumentTest`, `LatexPravilaTest`, `LatexGreskaTest`, `LatexRenderTest` with `MockRestServiceServer`,
  `RenderVarijanteTest`, `OcenaPoljaTest`, `PoljaJsonTest`, `GrupaZadatakaServiceTest`, `VarijantaServiceTest` (Mockito with fake repositories over lists),
  `LatexPreambulaServiceTest`, the `rest/banka/*RestTest` `@WebMvcTest`s and `PublicMedijRestTest`). **`BankaRepositoryDbTest`, `GrupaZadatakaServiceDbTest`,
  `VarijantaServiceDbTest`, `LatexPreambulaServiceDbTest` and `BankaPretragaDbTest` need a real MySQL** (`SPRING_DATASOURCE_URL=jdbc:mysql://localhost:3307/gftest`,
  the throwaway `gfs-redizajn-mysql`, never `shared-mysql`): they are `@SpringBootTest` without `@Transactional`, commit for real, mock only `LatexRender`
  (fixed SVG) and clean up through JDBC; the locking tests use real second transactions.
