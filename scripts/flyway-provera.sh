#!/usr/bin/env bash
# Lokalna provera Flyway migracija (V1 baseline, V2-V4 idempotentne, i svaka sledeća) nad pet početnih stanja šeme:
#   prazna         - prazna baza (kao CI gftest): očekivano sve od V1 izvršeno
#   gf             - šema produkcione baze pre onboardinga: očekivano baseline 1 + sve migracije posle V1
#   gf_staging     - šema staging baze (onboarding već postoji): očekivano baseline 1 + V2 (no-op) + ostale
#   vec_migrirana  - gf_staging šema kojoj su objekti svih migracija od V3 nadalje (V3, V4, V6, V7 uživo, ...) već ručno
#                    primenjeni, a Flyway istorije nema (kao reset staging baze iz dump-a posle migracije):
#                    baseline 1 + V2 i sve sledeće moraju da prođu kao no-op
#   rollback       - šema gf, novi jar je migrira do kraja i staje; JDBC upiše predmet, prezentaciju i INFO slajd, pa stara
#                    slika (OLD_IMAGE, trenutna prod slika) mora da startuje nad novom šemom, prođe jedan PUT slajda i
#                    pokrene pa završi izvođenje (upis u izvodjenja bez novih kolona; rollback bez DB posla: DEFAULT u
#                    DDL-u, nullable kolone, Flyway preskače buduće verzije). Preskače se sa porukom kad slike OLD_IMAGE
#                    nema.
# Za svaki scenario pravi bazu ${DB_PREFIX}<scenario> u test MySQL-u, učita dump šeme (bez podataka), pokrene jar
# (ddl-auto=validate) i ispiše flyway_schema_history. Izlaz != 0 ako bilo koji scenario ne prođe.
#
# Pre pokretanja: ./mvnw -B -DskipTests package. Test MySQL ne treba pripremati: skripta ga sama podiže (zaustavljen
# kontejner `docker start`, nepostojeći `docker run` sa mysql:8.0, --tmpfs /var/lib/mysql, bez volumena) i na kraju gasi,
# ali samo ako nijedna druga instanca skripte ne radi (flock, pa radi i kad se provere iz više worktree-ova pokrenu
# istovremeno) i ako ga je skripta sama podigla: kontejner koji je već radio (npr. ručno pokrenut za ./mvnw testove)
# ostaje da radi.
# Promenljive: MYSQL_CONTAINER (gfs-redizajn-mysql), MYSQL_PORT (3307), APP_PORT (18082), DB_PREFIX (fw_; svaki worktree
#              svoj, npr. fw_mcp_, da paralelne provere ne brišu tuđe baze), OLD_IMAGE (gfs-backend:latest),
#              SCHEMA_DIR (/data/tmp/redizajn-schema, fajlovi gf.sql i gf_staging.sql), START_TIMEOUT (120 s; start
#              traje 20-45 s kad paralelno rade i drugi build-ovi), MYSQL_IMAGE (mysql:8.0), MYSQL_START_TIMEOUT (90 s),
#              LOCK_DIR (${TMPDIR:-/tmp}; lock fajlovi i oznaka "podigla skripta", po imenu kontejnera).
# Nikad ne pokretati nad shared-mysql (3306): skripta briše i ponovo pravi baze ${DB_PREFIX}*.
set -euo pipefail

MYSQL_CONTAINER="${MYSQL_CONTAINER:-gfs-redizajn-mysql}"
MYSQL_PORT="${MYSQL_PORT:-3307}"
APP_PORT="${APP_PORT:-18082}"
DB_PREFIX="${DB_PREFIX:-fw_}"
OLD_IMAGE="${OLD_IMAGE:-gfs-backend:latest}"
SCHEMA_DIR="${SCHEMA_DIR:-/data/tmp/redizajn-schema}"
START_TIMEOUT="${START_TIMEOUT:-120}"
MYSQL_IMAGE="${MYSQL_IMAGE:-mysql:8.0}"
MYSQL_START_TIMEOUT="${MYSQL_START_TIMEOUT:-90}"
LOCK_DIR="${LOCK_DIR:-${TMPDIR:-/tmp}}"
MIGRATIONS="src/main/resources/db/migration"
SCENARIJI=(prazna gf gf_staging vec_migrirana rollback)

cd "$(dirname "$0")/.."

if [[ "$MYSQL_PORT" == "3306" ]]; then
  echo "MYSQL_PORT=3306 je shared-mysql, odbijam." >&2
  exit 2
fi
# skripta kontejner i zaustavlja, pa ni shared-mysql ne sme da bude zadat
if [[ ! "$MYSQL_CONTAINER" =~ ^[a-zA-Z0-9][a-zA-Z0-9_.-]*$ || "$MYSQL_CONTAINER" == shared-mysql ]]; then
  echo "MYSQL_CONTAINER mora biti ime test kontejnera (ne shared-mysql)." >&2
  exit 2
fi
# prefiks ide u ime baze (SQL) i u ime kontejnera stare slike
if [[ ! "$DB_PREFIX" =~ ^[a-z][a-z0-9_]{0,30}$ ]]; then
  echo "DB_PREFIX mora odgovarati ^[a-z][a-z0-9_]{0,30}\$." >&2
  exit 2
fi
if [[ ! "$APP_PORT" =~ ^[0-9]{4,5}$ ]]; then
  echo "APP_PORT mora biti broj porta." >&2
  exit 2
fi

shopt -s nullglob
jar=""
for j in target/*.jar; do [[ "$j" == *-plain.jar ]] || { jar="$j"; break; }; done
if [[ -z "$jar" ]]; then
  echo "Nema jar-a u target/. Prvo: ./mvnw -B -DskipTests package" >&2
  exit 2
fi

mysql_exec() { docker exec -i "$MYSQL_CONTAINER" mysql -uroot "$@"; }

app_pid=""
log=""
stara_app="${DB_PREFIX}rollback-app"
zaustavi_app() {
  if [[ -n "$app_pid" ]] && kill -0 "$app_pid" 2>/dev/null; then
    kill "$app_pid" 2>/dev/null || true
    local i
    for ((i = 0; i < 20; i++)); do   # do 10 s za uredno gašenje, pa SIGKILL
      kill -0 "$app_pid" 2>/dev/null || break
      sleep 0.5
    done
    kill -9 "$app_pid" 2>/dev/null || true
    wait "$app_pid" 2>/dev/null || true
  fi
  app_pid=""
}
zaustavi_staru() { docker rm -f "$stara_app" >/dev/null 2>&1 || true; }

# --- test MySQL: podizanje i gašenje bez preduslova ---------------------------------------------------------------------
# fd 9: kratak ekskluzivni lock za podizanje i gašenje; fd 8: deljeni lock koji drži svaka instanca dok radi (poslednja
# koja ga pusti gasi kontejner). Oba su po imenu kontejnera, pa DB_PREFIX ostaje po worktree-u, a kontejner je jedan.
lock_osnova="$LOCK_DIR/flyway-provera-${MYSQL_CONTAINER}"
oznaka_podigla_skripta="$lock_osnova.podigla-skripta"
exec 9>"$lock_osnova.postavka.lock" 8>"$lock_osnova.instance.lock"
mysql_obezbeden=""

mysql_spreman() {  # preko TCP-a: privremeni server iz entrypoint-a (samo socket) se ne računa
  docker exec "$MYSQL_CONTAINER" mysqladmin -h127.0.0.1 -uroot --silent ping >/dev/null 2>&1
}

obezbedi_mysql() {
  local stanje i
  mysql_obezbeden=1
  flock -x 9
  if docker inspect "$MYSQL_CONTAINER" >/dev/null 2>&1; then
    stanje="$(docker inspect -f '{{.State.Running}}' "$MYSQL_CONTAINER")"
  else
    stanje="nema"
  fi
  case "$stanje" in
    true) ;;
    false)
      echo "MySQL: kontejner $MYSQL_CONTAINER je zaustavljen, pokrećem"
      : >"$oznaka_podigla_skripta"
      docker start "$MYSQL_CONTAINER" >/dev/null
      ;;
    nema)
      echo "MySQL: kontejner $MYSQL_CONTAINER ne postoji, pravim ($MYSQL_IMAGE, tmpfs, port $MYSQL_PORT)"
      : >"$oznaka_podigla_skripta"
      if ! docker run -d --name "$MYSQL_CONTAINER" --tmpfs /var/lib/mysql \
        -e MYSQL_ALLOW_EMPTY_PASSWORD=yes -p "127.0.0.1:${MYSQL_PORT}:3306" "$MYSQL_IMAGE" >/dev/null; then
        rm -f "$oznaka_podigla_skripta"
        echo "MySQL: docker run nije uspeo (port $MYSQL_PORT zauzet?)" >&2
        exit 2
      fi
      ;;
    *)
      echo "MySQL: neočekivano stanje kontejnera: $stanje" >&2
      exit 2
      ;;
  esac
  for ((i = 0; i < MYSQL_START_TIMEOUT; i++)); do
    mysql_spreman && break
    sleep 1
  done
  if ! mysql_spreman; then
    echo "MySQL: $MYSQL_CONTAINER nije postao spreman za ${MYSQL_START_TIMEOUT} s" >&2
    exit 2
  fi
  flock -s 8   # od sada se računam kao aktivna instanca
  flock -u 9
}

pusti_mysql() {
  [[ -n "$mysql_obezbeden" ]] || return 0
  flock -x 9                  # dok držim ovo, nova instanca ne može da krene (čeka u obezbedi_mysql)
  flock -u 8                  # pustim svoj deljeni lock
  if flock -xn 8; then        # dobijen ekskluzivno = nijedna druga instanca ne drži deljeni
    if [[ -e "$oznaka_podigla_skripta" ]]; then
      echo "MySQL: nijedna druga provera ne radi, gasim $MYSQL_CONTAINER"
      docker stop -t 10 "$MYSQL_CONTAINER" >/dev/null 2>&1 || true
      rm -f "$oznaka_podigla_skripta"
    fi
    flock -u 8
  fi
  flock -u 9
}

pocisti() { zaustavi_app; zaustavi_staru; pusti_mysql; }
trap pocisti EXIT
obezbedi_mysql

# curl iz kontejnera stare slike: od prijave API traži sesiju nastavnika i proveru porekla, pa svi zahtevi dele kolačić.
curl_stara() {
  docker exec "$stara_app" curl -b /tmp/sesija -c /tmp/sesija -H 'Sec-Fetch-Site: same-origin' \
    -H 'Content-Type: application/json' "$@"
}

# Stara slika nad bazom $1 (posle novog jar-a): kontejner u mrežnom prostoru test MySQL-a (127.0.0.1:3306 je on), Started,
# pa kroz curl iz kontejnera prijava (javna lozinka dev profila), PUT INFO slajda $3, pokretanje izvođenja prezentacije $2
# ("ne čuvaj") i komanda ZAVRSI. Vraća 0 kad PUT vrati izmenjen naslov, pokretanje vrati izvođenje sa kodom i ZAVRSI odgovori 200.
proba_stare_slike() {
  local db="$1" prezentacija="$2" slajd="$3" stari_log="$4" i stanje odgovor izv http
  zaustavi_staru
  docker run -d --rm --name "$stara_app" --network "container:$MYSQL_CONTAINER" \
    -e SPRING_PROFILES_ACTIVE=dev \
    -e SPRING_DATASOURCE_URL="jdbc:mysql://127.0.0.1:3306/${db}" \
    -e SPRING_DATASOURCE_USERNAME=root \
    -e SPRING_DATASOURCE_PASSWORD= \
    -e SERVER_PORT="$APP_PORT" \
    -e GFS_MEDIJI_DIR=/tmp/gfs-mediji \
    "$OLD_IMAGE" >/dev/null
  stanje="timeout"
  for ((i = 0; i < START_TIMEOUT; i++)); do
    # --rm briše kontejner (i log) kad izađe, pa se log prepisuje u fajl svake sekunde
    docker logs "$stara_app" >"$stari_log" 2>&1 || { stanje="izašao"; break; }
    if grep -q "Started GfsSystemApplication" "$stari_log"; then stanje="ok"; break; fi
    sleep 1
  done
  if [[ "$stanje" != "ok" ]]; then
    echo "STARA SLIKA: NEUSPEH ($stanje), log: $stari_log"
    grep -E "ERROR|Caused by|Exception" "$stari_log" | head -n 15 || true
    zaustavi_staru
    return 1
  fi
  echo "STARA SLIKA: OK ($(grep -o 'Started GfsSystemApplication in [0-9.]* seconds' "$stari_log"))"
  grep -E "Flyway|Successfully validated|Schema .* is up to date|newer than" "$stari_log" \
    | sed -E 's/^.*(INFO|WARN|ERROR) +[0-9]+ --- (\[[^]]*\] *)+[^ ]+ +: /  /' || true
  if ! odgovor="$(curl_stara -fsS -o /dev/null -X POST --data '{"korisnik":"nastavnik","lozinka":"gfs-dev-lozinka"}' \
    "http://127.0.0.1:${APP_PORT}/auth/prijava" 2>&1)"; then
    docker logs "$stara_app" >"$stari_log" 2>&1 || true
    zaustavi_staru
    echo "POST /auth/prijava (stara slika): NEUSPEH, log: $stari_log"
    printf '  %s\n' "${odgovor:0:300}"
    return 1
  fi
  odgovor="$(curl_stara -fsS -X PUT \
    --data '{"tip":"INFO","naslov":"Rollback proba","postepeno":false}' \
    "http://127.0.0.1:${APP_PORT}/slajdovi/${slajd}" 2>&1)" || odgovor="PUT nije uspeo: $odgovor"
  if [[ "$odgovor" != *'"naslov":"Rollback proba"'* ]]; then
    docker logs "$stara_app" >"$stari_log" 2>&1 || true
    zaustavi_staru
    echo "PUT /slajdovi/$slajd (stara slika): NEUSPEH, log: $stari_log"
    printf '  %s\n' "${odgovor:0:300}"
    return 1
  fi
  echo "PUT /slajdovi/$slajd (stara slika): OK"
  # izvođenje: INSERT u izvodjenja bez novih kolona (DEFAULT u DDL-u), pa ZAVRSI; odgovor počinje sa {"id":<izvođenje>
  odgovor="$(curl_stara -fsS -X POST --data '{"cuvanje":false}' \
    "http://127.0.0.1:${APP_PORT}/prezentacije/${prezentacija}/izvodjenja" 2>&1)" || odgovor="POST nije uspeo: $odgovor"
  izv="$(sed -nE 's/^\{"id":([0-9]+),.*/\1/p' <<<"$odgovor")"
  if [[ -z "$izv" || "$odgovor" != *'"kod":"'* ]]; then
    docker logs "$stara_app" >"$stari_log" 2>&1 || true
    zaustavi_staru
    echo "POST /prezentacije/$prezentacija/izvodjenja (stara slika): NEUSPEH, log: $stari_log"
    printf '  %s\n' "${odgovor:0:300}"
    return 1
  fi
  echo "POST /prezentacije/$prezentacija/izvodjenja (stara slika): OK (izvođenje $izv)"
  http="$(curl_stara -sS -o /dev/null -w '%{http_code}' -X POST \
    --data '{"tip":"ZAVRSI"}' "http://127.0.0.1:${APP_PORT}/izvodjenja/${izv}/komande" 2>&1)" || http="curl: $http"
  docker logs "$stara_app" >"$stari_log" 2>&1 || true
  zaustavi_staru
  if [[ "$http" == "200" ]]; then
    echo "POST /izvodjenja/$izv/komande ZAVRSI (stara slika): OK"
    return 0
  fi
  echo "POST /izvodjenja/$izv/komande ZAVRSI (stara slika): NEUSPEH ($http), log: $stari_log"
  return 1
}

neuspeli=()
preskoceni=()
prosli=()
for s in "${SCENARIJI[@]}"; do
  db="${DB_PREFIX}${s}"
  echo "==================== scenario: $s (baza $db)"
  if [[ "$s" == "rollback" ]] && ! docker image inspect "$OLD_IMAGE" >/dev/null 2>&1; then
    echo "PRESKOČENO: nema slike $OLD_IMAGE (OLD_IMAGE)"
    preskoceni+=("$s")
    continue
  fi
  mysql_exec -e "DROP DATABASE IF EXISTS \`$db\`; CREATE DATABASE \`$db\` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"
  if [[ "$s" != "prazna" ]]; then
    dump="$SCHEMA_DIR/$s.sql"
    [[ "$s" == "vec_migrirana" ]] && dump="$SCHEMA_DIR/gf_staging.sql"
    [[ "$s" == "rollback" ]] && dump="$SCHEMA_DIR/gf.sql"
    [[ -f "$dump" ]] || { echo "Nema dump-a $dump" >&2; exit 2; }
    mysql_exec "$db" < "$dump"
  fi
  if [[ "$s" == "vec_migrirana" ]]; then
    # objekti svih migracija od V3 nadalje već postoje, ali bez flyway_schema_history (po broju verzije, ne po imenu)
    for f in $(printf '%s\n' "$MIGRATIONS"/V*__*.sql | sort -V); do
      v="$(basename "$f" | sed -E 's/^V([0-9]+)__.*/\1/')"
      if ((v >= 3)); then
        echo "  ručno primenjeno: $(basename "$f")"
        mysql_exec "$db" < "$f"
      fi
    done
  fi

  log="$(mktemp "/tmp/flyway-provera-${DB_PREFIX}$s.XXXX.log")"
  SPRING_PROFILES_ACTIVE=dev \
  SPRING_DATASOURCE_URL="jdbc:mysql://localhost:${MYSQL_PORT}/${db}" \
  SPRING_DATASOURCE_USERNAME=root \
  SPRING_DATASOURCE_PASSWORD='' \
  SERVER_PORT="$APP_PORT" \
    java -jar "$jar" >"$log" 2>&1 8>&- 9>&- &   # dete ne nasleđuje lock fd-ove
  app_pid=$!

  rezultat="timeout"
  for ((i = 0; i < START_TIMEOUT; i++)); do
    if grep -q "Started GfsSystemApplication" "$log"; then rezultat="ok"; break; fi
    if ! kill -0 "$app_pid" 2>/dev/null; then rezultat="izašao"; break; fi
    sleep 1
  done
  zaustavi_app

  if [[ "$rezultat" == "ok" ]]; then
    echo "START: OK ($(grep -o 'Started GfsSystemApplication in [0-9.]* seconds' "$log"))"
  else
    echo "START: NEUSPEH ($rezultat), log: $log"
    grep -E "ERROR|Caused by|Exception" "$log" | head -n 15 || true
    neuspeli+=("$s")
  fi
  grep -E "Flyway|Migrating schema|Successfully (applied|baselined|validated)|Creating Schema History" "$log" \
    | sed -E 's/^.*(INFO|WARN|ERROR) +[0-9]+ --- (\[[^]]*\] *)+[^ ]+ +: /  /' || true

  if [[ "$s" == "rollback" && "$rezultat" == "ok" ]]; then
    # podaci koje stara slika menja: predmet, prezentacija i INFO slajd (bez novih kolona, kao što ih stara slika piše)
    read -r prezentacija slajd < <(mysql_exec -N -B "$db" -e "
      INSERT INTO predmeti (naziv) VALUES ('Rollback proba');
      INSERT INTO prezentacije (predmet_id, naziv, takmicenje, telefon_prikaz, detalji_dozvoljeni, kreirano, izmenjeno)
        VALUES (LAST_INSERT_ID(), 'Rollback proba', 0, 'DUGMAD', 0, NOW(6), NOW(6));
      SET @prezentacija := LAST_INSERT_ID();
      INSERT INTO slajdovi (prezentacija_id, rb, tip, naslov, sadrzaj, postepeno)
        VALUES (@prezentacija, 1, 'INFO', 'Pre rollback-a', 'Tekst slajda', 0);
      SELECT @prezentacija, LAST_INSERT_ID();")
    if ! proba_stare_slike "$db" "$prezentacija" "$slajd" "${log%.log}-stara.log"; then
      neuspeli+=("$s")
      rezultat="stara slika"
    fi
  fi
  [[ "$rezultat" == "ok" ]] && prosli+=("$s")

  echo "flyway_schema_history:"
  mysql_exec -t "$db" -e "SELECT version, description, success FROM flyway_schema_history ORDER BY installed_rank" \
    2>/dev/null || echo "  (nema tabele flyway_schema_history)"
done

echo "===================="
if ((${#preskoceni[@]})); then
  echo "Preskočeni scenariji: ${preskoceni[*]}"
fi
if ((${#neuspeli[@]})); then
  echo "NEUSPEŠNI scenariji: ${neuspeli[*]}"
  exit 1
fi
echo "Svi scenariji prolaze: ${prosli[*]}"
