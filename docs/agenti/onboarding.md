# Onboarding (javni upis studenata)
Pročitaj kad: radiš na `/public/upis/{token}`, `OnboardingService`, WhatsApp linku grupe, vCard izvozu kontakata, kanonskom indeksu ili E.164 telefonima.

## Onboarding

A teacher opens a session for a group (`POST /grupe/{id}/onboarding`, link/QR with a 32-char token), students submit
the public form, the teacher accepts or rejects (`OnboardingRest`, `/onboarding/{id}/...`; accepting creates the
`Student` in the session's group). Logic lives in `OnboardingService`, field rules in `validation/PrijavaPP`.
- **Public API is only `/public/upis/{token}`** (`PublicUpisRest`: `GET` info, `POST` submit; 404 unknown token,
  410 closed, 406 for an unacceptable `Accept` before the service runs). It has no auth: the frontend nginx serves it
  as `/api/public/upis/...`, and the only API prefix the host nginx exempts from basic-auth is `/api/public/` (its
  public-path regex also exempts the SPA route `/upis/`, assets and hashed bundles, none of which reach the backend).
  Any new mapping under `/public/**` is therefore unauthenticated on the internet automatically: put only
  student-facing endpoints there.
- **WhatsApp group link:** `grupe.wa_link` (Flyway `V9`), set by the teacher with `PATCH /grupe/{id}/wa-link`
  (`{"waLink": "<link>"|null}`, key required and unknown fields 400 like `PragProlazaCmd`; null/blank removes it). `utility/WaLink`
  accepts what WhatsApp shares (with or without scheme, `www.`, `invite/`, a query) and stores only
  `https://chat.whatsapp.com/<10-40 alnum>`; anything else is 400, because the link is shown on the public form. The public
  `POST /public/upis/{token}` returns it in `PodnetaPrijavaInfo.waLink` (after a successful submit only, never in `GET`), and
  `GrupaPregledInfo.waLink` carries it to the group page.
- **Contacts for the phone:** `GET /grupe/{id}/kontakti.vcf` (behind basic-auth, never under `/public`): one vCard 3.0 file
  (`utility/VCard`, UTF-8, CRLF, RFC 2426 escaping) with every student of the group that has a phone or an email, ordered by
  index; numbers normalized to `+381...` (`utility/Telefon`), the group name as the name suffix and `CATEGORIES`
  ("Ana Petrović GD-2026"), `Content-Disposition: attachment` with an ASCII file name, `Cache-Control: no-store`.
- **Only new students:** dedupe by (canonical index, enrollment year) against `studenti`, against pending submissions in
  the same session, on edit and on accept. `IndeksUtil.kanonski` strips whitespace, upper-cases, drops a `/YYYY` suffix equal to the
  year and leading zeros of the number (`"gd 01/2026"` + 2026 -> `GD1`); `POST /studenti` and `PUT /studenti/{id}` store the same form.
  The public form sends `GD` + number and the year separately; the year is proposed from the session's group but the student may change
  it (2000 to current school year + 1, `PrijavaPP.maxGodina`): the accepted student goes into the **session's group** with **their own**
  `godina` (a student who enrolled earlier keeps their real generation, so the index pair stays unique).
- **Phone numbers are E.164** (`utility/Telefon.uE164`): `+...` kept, `00...` -> `+...`, a leading `0` -> `+381` (Serbia), `381` + 8-10 digits
  -> `+381...`; spaces, dashes, dots, slashes and parentheses ignored; anything else is 400 `Broj telefona nije ispravan. ...`. Applied by
  `PrijavaPP` (public form and the teacher's edit of a submission) and `StudentService` (manual add/edit; an unchanged legacy value is kept
  so an old record can still be edited). The vCard export still goes through `Telefon.uMedjunarodni`, which passes E.164 through. V16
  normalizes only the unambiguous stored forms (see `docs/agenti/baza-i-migracije.md`).
- **Concurrency:** every change to a session (submit, accept, reject, accept-all, edit, `PATCH`) first locks the session
  row (`findByTokenForUpdate` / `findByIdForUpdate`, `PESSIMISTIC_WRITE`) inside the same `@Transactional` method.
- **Time** comes from the `Clock` bean in `GfsSystemApplication`; use `LocalDateTime.now(clock)`, tests use `Clock.fixed`.
- **Errors never leak:** `ApiExceptionHandler` maps unreadable JSON to 400 "Neispravan format podataka.", a bad path
  parameter to 400, Spring's own 404/405/415 to their status, and anything unexpected to 500 "Sistemska greška." (the
  exception text goes only to the log). The client IP for the log is the first `X-Forwarded-For` element (log only).
- Tests: `OnboardingServiceTest` (Mockito) and `rest/PublicUpisRestTest` (`@WebMvcTest`, mocked service) run without a DB.
