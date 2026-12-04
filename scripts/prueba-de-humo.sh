#!/usr/bin/env bash
# Prueba de humo del contrato (CE2-7). Recorre todas las operaciones de docs/api/openapi.yaml contra
# una API levantada, compara cada código HTTP con el que espera el contrato y al terminar borra de la
# base todo lo que creó. La API solo hace bajas lógicas: por eso la limpieza va por SQL.
#
#   scripts/prueba-de-humo.sh            # local: localhost:8080 y el Postgres de docker-compose.yml
#
#   PICA_URL=https://pica-hydra.duckdns.org \
#   PICA_SSH="-i $HOME/.ssh/pica-staging.pem ubuntu@pica-hydra.duckdns.org" \
#   scripts/prueba-de-humo.sh            # staging (el CI lo corre solo después de cada deploy)
#
# Variables:
#   PICA_URL             default http://localhost:8080
#   PICA_SSH             argumentos de ssh para llegar a la instancia; la limpieza corre psql en el
#                        contenedor db de /opt/pica. Sin esto usa el Postgres local.
#   PICA_ADMIN_USER      default admin
#   PICA_ADMIN_PASSWORD  si no está: con PICA_SSH se lee del .env de la instancia; si no, se pide
#   PICA_DB_CONTAINER    contenedor del Postgres local, default tournament_postgres
#
# Necesita bash 4, curl, jq y openssl. Sale con 1 si un paso no da lo que dice el contrato, si
# queda una operación sin probar o si la limpieza deja algo.

set -euo pipefail

RAIZ=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
CONTRATO="$RAIZ/docs/api/openapi.yaml"
URL=${PICA_URL:-http://localhost:8080}
URL=${URL%/}
ADMIN_USER=${PICA_ADMIN_USER:-admin}

for comando in curl jq openssl; do
    command -v "$comando" >/dev/null || { echo "Falta $comando" >&2; exit 1; }
done

ES_LOCAL='^https?://(localhost|127\.0\.0\.1)(:|/|$)'
if [[ -z ${PICA_SSH:-} && ! $URL =~ $ES_LOCAL ]]; then
    echo "Para limpiar en $URL hace falta PICA_SSH (sin eso limpiaría la base local)" >&2
    exit 1
fi

# --- Marcas de la corrida ----------------------------------------------------------------------
# Todo lo que se crea las lleva y la limpieza borra solo eso. Se conocen antes de mandar cada
# pedido, así que se limpia aunque el script se corte sin leer una respuesta.

CORRIDA="humo-$(date -u +%m%d%H%M%S)$(openssl rand -hex 2)"
AGENTE="pica-$CORRIDA"              # User-Agent: marca los refresh tokens, también los del admin
ROL="HUMO_${CORRIDA#humo-}"
ROL=${ROL^^}
USER_REG="$CORRIDA-r"               # el del registro: queda pendiente de verificación
USER_ADM="$CORRIDA-u"               # el que da de alta el admin
dni() { printf '9%07d' $(( $(od -An -N4 -tu4 /dev/urandom) % 10000000 )); }
DNI_REG=$(dni)
DNI_PER=$(dni)
while [[ $DNI_PER == "$DNI_REG" ]]; do DNI_PER=$(dni); done
clave() { printf 'Humo%s7' "$(openssl rand -hex 6)"; }
CLAVE_1=$(clave)
CLAVE_2=$(clave)
CLAVE_3=$(clave)

# --- Base de datos (solo para la limpieza) -----------------------------------------------------

read -r -d '' PSQL_REMOTO <<'EOF' || true
cd /opt/pica || exit 1
if docker info >/dev/null 2>&1; then d=docker; else d="sudo -n docker"; fi
exec $d compose exec -T db sh -c 'exec psql -X -q -t -A -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
EOF

read -r -d '' CLAVE_REMOTA <<'EOF' || true
{ cat /opt/pica/.env 2>/dev/null || sudo -n cat /opt/pica/.env; } \
    | sed -n 's/^ADMIN_INITIAL_PASSWORD=//p' | sed -e 's/^"\(.*\)"$/\1/' -e "s/^'\(.*\)'$/\1/"
EOF

# PICA_SSH son varios argumentos a propósito (-i clave usuario@host)
remoto() {
    # shellcheck disable=SC2086
    ssh -o BatchMode=yes $PICA_SSH "$1"
}

sql() {
    if [[ -n ${PICA_SSH:-} ]]; then
        remoto "$PSQL_REMOTO"
    else
        docker exec -i "${PICA_DB_CONTAINER:-tournament_postgres}" \
            psql -X -q -t -A -v ON_ERROR_STOP=1 -U postgres -d tournament_db
    fi
}

if [[ -z ${PICA_ADMIN_PASSWORD:-} ]]; then
    if [[ -n ${PICA_SSH:-} ]]; then
        PICA_ADMIN_PASSWORD=$(remoto "$CLAVE_REMOTA")
    elif [[ -t 0 ]]; then
        read -rsp "Clave de $ADMIN_USER: " PICA_ADMIN_PASSWORD
        echo
    fi
fi
[[ -n ${PICA_ADMIN_PASSWORD:-} ]] || { echo "Falta la clave del admin (PICA_ADMIN_PASSWORD)" >&2; exit 1; }
export PICA_ADMIN_PASSWORD    # jq la lee del entorno: como argumento se vería en ps
if [[ ${GITHUB_ACTIONS:-} == true ]]; then
    echo "::add-mask::$PICA_ADMIN_PASSWORD"
fi

echo "Prueba de humo contra $URL (corrida $CORRIDA)"

# Antes de crear nada: si no se puede limpiar, no se arranca. El margen de un minuto cubre una
# diferencia de reloj entre la API y la base; con las marcas únicas no alcanza a nada ajeno.
if ! previo=$(sql <<SQL
SELECT now() - interval '1 minute',
       (SELECT count(*) FROM usuario WHERE username LIKE '$CORRIDA-%')
     + (SELECT count(*) FROM persona WHERE nro_doc IN ('$DNI_REG', '$DNI_PER'))
     + (SELECT count(*) FROM rol WHERE nombre = '$ROL')
     + (SELECT count(*) FROM torneo WHERE nombre = '$CORRIDA')
     + (SELECT count(*) FROM equipo WHERE nombre LIKE '$CORRIDA%');
SQL
); then
    echo "No llego a la base: sin eso no se puede limpiar, así que no arranco" >&2
    exit 1
fi
IFS='|' read -r INICIO OCUPADOS <<<"$previo"
if [[ $OCUPADOS != 0 ]]; then
    echo "Algún documento o nombre de la corrida ya existe; volver a correr" >&2
    exit 1
fi

TMP=$(mktemp -d)

limpiar() {
    local estado=$?
    trap - EXIT INT TERM
    echo
    echo "Limpieza"
    # Ctrl+C también mata al curl, pero la API igual termina el pedido que ya recibió: si se limpia
    # enseguida, lo que guarda después queda afuera. Se le da tiempo, y si aun así la transacción choca
    # con algo recién guardado, se repite.
    if (( ${EN_VUELO:-0} )); then
        echo "  esperando el pedido que quedó en vuelo"
        sleep 3
    fi
    local intento salida quedan="" usuarios=0 personas=0 roles=0 tokens=0 u p r t
    for intento in 1 2 3; do
        if salida=$(borrar_corrida 2>"$TMP/sql.err"); then
            IFS='|' read -r u p r t <<<"$(sed -n 1p <<<"$salida")"
            usuarios=$((usuarios + u)) personas=$((personas + p)) roles=$((roles + r)) tokens=$((tokens + t))
            quedan=$(sed -n 2p <<<"$salida")
            [[ $quedan == 0 ]] && break
        fi
        if (( intento < 3 )); then sleep 2; fi
    done
    if [[ -z $quedan ]]; then
        sed 's/^/  /' "$TMP/sql.err" >&2
        echo "  ✗ no se pudo limpiar: buscar $CORRIDA en la base" >&2
        exit 1
    fi
    rm -rf "$TMP"
    echo "  borrados: $usuarios usuarios, $personas personas, $roles rol, $tokens refresh tokens"
    if [[ $quedan != 0 ]]; then
        echo "  ✗ quedaron $quedan filas de $CORRIDA" >&2
        exit 1
    fi
    echo "  ✓ sin rastros de la corrida en la base"
    exit "$estado"
}

# Una transacción: o se borra todo lo de la corrida o nada. Imprime lo borrado y lo que queda.
borrar_corrida() {
    sql <<SQL
BEGIN;
CREATE TEMP TABLE humo_u ON COMMIT DROP AS
    SELECT id, persona_id FROM usuario WHERE username LIKE '$CORRIDA-%' AND creado_en >= '$INICIO';
CREATE TEMP TABLE humo_p ON COMMIT DROP AS
    SELECT persona_id AS id FROM humo_u
    UNION SELECT id FROM persona WHERE nro_doc IN ('$DNI_REG', '$DNI_PER') AND creado_en >= '$INICIO';
CREATE TEMP TABLE humo_r ON COMMIT DROP AS
    SELECT id FROM rol WHERE nombre = '$ROL' AND creado_en >= '$INICIO';
CREATE TEMP TABLE humo_tor ON COMMIT DROP AS
    SELECT id FROM torneo WHERE nombre = '$CORRIDA' AND creado_en >= '$INICIO';
CREATE TEMP TABLE humo_t ON COMMIT DROP AS
    SELECT id FROM refresh_token
    WHERE usuario_id IN (SELECT id FROM humo_u) OR (user_agent = '$AGENTE' AND creado_en >= '$INICIO');
SELECT (SELECT count(*) FROM humo_u), (SELECT count(*) FROM humo_p),
       (SELECT count(*) FROM humo_r), (SELECT count(*) FROM humo_t);
DELETE FROM refresh_token WHERE id IN (SELECT id FROM humo_t);
DELETE FROM reemplazo
    WHERE inscripcion_id IN (SELECT id FROM inscripcion
        WHERE torneo_id IN (SELECT id FROM humo_tor) OR usuario_id IN (SELECT id FROM humo_u));
DELETE FROM movimiento
    WHERE inscripcion_id IN (SELECT id FROM inscripcion
        WHERE torneo_id IN (SELECT id FROM humo_tor) OR usuario_id IN (SELECT id FROM humo_u));
DELETE FROM movimiento
    WHERE billetera_id IN (SELECT id FROM billetera WHERE usuario_id IN (SELECT id FROM humo_u));
DELETE FROM cuenta_bancaria WHERE usuario_id IN (SELECT id FROM humo_u);
DELETE FROM billetera WHERE usuario_id IN (SELECT id FROM humo_u);
DELETE FROM nomina
    WHERE inscripcion_id IN (SELECT id FROM inscripcion
        WHERE torneo_id IN (SELECT id FROM humo_tor) OR usuario_id IN (SELECT id FROM humo_u));
DELETE FROM inscripcion
    WHERE torneo_id IN (SELECT id FROM humo_tor) OR usuario_id IN (SELECT id FROM humo_u);
DELETE FROM usuario_equipo
    WHERE equipo_id IN (SELECT id FROM equipo WHERE capitan_id IN (SELECT id FROM humo_u));
DELETE FROM equipo WHERE capitan_id IN (SELECT id FROM humo_u);
DELETE FROM torneo WHERE id IN (SELECT id FROM humo_tor);
DELETE FROM notificacion WHERE usuario_id IN (SELECT id FROM humo_u);
DELETE FROM usuario_rol WHERE usuario_id IN (SELECT id FROM humo_u) OR rol_id IN (SELECT id FROM humo_r);
DELETE FROM rol_permiso WHERE rol_id IN (SELECT id FROM humo_r);
DELETE FROM usuario WHERE id IN (SELECT id FROM humo_u);
DELETE FROM persona WHERE id IN (SELECT id FROM humo_p);
DELETE FROM rol WHERE id IN (SELECT id FROM humo_r);
COMMIT;
SELECT (SELECT count(*) FROM usuario WHERE username LIKE '$CORRIDA-%')
     + (SELECT count(*) FROM persona WHERE nro_doc IN ('$DNI_REG', '$DNI_PER'))
     + (SELECT count(*) FROM rol WHERE nombre = '$ROL')
     + (SELECT count(*) FROM torneo WHERE nombre = '$CORRIDA')
     + (SELECT count(*) FROM refresh_token WHERE user_agent = '$AGENTE');
SQL
}
trap limpiar EXIT
trap 'exit 130' INT TERM

# --- Pedidos -----------------------------------------------------------------------------------

declare -A PROBADAS=()
RESP=""
EN_VUELO=0

# pedir ESPERADO METODO OPERACION [RUTA] [TOKEN] [BODY]
# ESPERADO es el código HTTP, o "400:CODIGO" para comprobar también el codigo del ProblemDetail.
# OPERACION es la ruta tal como figura en el contrato; RUTA, la real (con ids y query).
pedir() {
    local esperado=${1%%:*} codigo_esperado="" metodo=$2 operacion=$3 ruta=${4:-$3} token=${5:-} body=${6:-}
    [[ $1 == *:* ]] && codigo_esperado=${1#*:}
    local args=(-sS -o "$TMP/resp" -w '%{http_code}' -X "$metodo" -A "$AGENTE" --max-time 30)
    [[ -n $token ]] && args+=(-H "Authorization: Bearer $token")
    [[ -n $body ]] && args+=(-H 'Content-Type: application/json' --data-binary @-)
    : >"$TMP/resp"
    local http
    EN_VUELO=1
    http=$(printf '%s' "$body" | curl "${args[@]}" "$URL$ruta" || true)
    EN_VUELO=0
    RESP=$(<"$TMP/resp")
    local codigo=""
    [[ -n $codigo_esperado ]] && codigo=$(jq -r '.codigo // empty' <<<"$RESP" 2>/dev/null || true)
    if [[ $http != "$esperado" || $codigo != "$codigo_esperado" ]]; then
        printf '  ✗ %s %-6s %s%s  (esperaba %s)\n' "$http" "$metodo" "$ruta" "${codigo:+ $codigo}" "$1"
        [[ -n $RESP ]] && printf '    %s\n' "$(head -c 400 <<<"$RESP")"
        exit 1
    fi
    PROBADAS["$metodo $operacion"]=1
    printf '  ✓ %s %-6s %s%s\n' "$http" "$metodo" "$operacion" "${codigo:+  $codigo}"
}

campo() { jq -er "$1" <<<"$RESP"; }

# Que el listado traiga lo que se acaba de crear (la búsqueda con q anda)
en_listado() {
    jq -e --argjson id "$1" 'any(.content[]; .id == $id)' <<<"$RESP" >/dev/null \
        || { echo "    ✗ el listado no trae el id $1"; exit 1; }
}

echo
echo "Públicas"
pedir 200 GET /.well-known/jwks.json
pedir 200 GET /api/v1/auth/public-key
pedir 201 POST /api/v1/auth/registro "" "" "$(jq -nc \
    --arg u "$USER_REG" --arg c "$CLAVE_1" --arg d "$DNI_REG" \
    '{username: $u, email: ($u + "@example.com"), password: $c, nombres: "Prueba", apellidos: "Humo",
      tipoDoc: "DNI", nroDoc: $d, fechaNacimiento: "1990-05-17"}')"
# Si la base que se va a limpiar no es la de la API, mejor enterarse ahora
[[ $(sql <<<"SELECT count(*) FROM usuario WHERE username = '$USER_REG';") == 1 ]] \
    || { echo "    ✗ el usuario del registro no está en la base que se limpia: ¿PICA_SSH apunta a otra?"; exit 1; }
pedir 202 POST /api/v1/auth/reenviar-verificacion "" "" "$(jq -nc --arg u "$USER_REG" '{email: ($u + "@example.com")}')"
pedir 400:TOKEN_INVALIDO GET /api/v1/auth/verificar "/api/v1/auth/verificar?token=no-existe"
pedir 400:CODIGO_INVALIDO POST /api/v1/auth/exchange "" "" '{"code":"no-existe"}'
pedir 200 POST /api/v1/auth/login "" "" "$(jq -nc --arg u "$ADMIN_USER" \
    '{identificador: $u, password: env.PICA_ADMIN_PASSWORD}')"
ADMIN=$(campo .accessToken)
ADMIN_REFRESH=$(campo .refreshToken)

echo
echo "Admin: roles y permisos"
pedir 200 GET /api/v1/admin/permisos "" "$ADMIN"
pedir 201 POST /api/v1/admin/roles "" "$ADMIN" "$(jq -nc --arg r "$ROL" '{nombre: $r, nombreAmigable: "Rol de la prueba de humo"}')"
ROL_ID=$(campo .id)
pedir 200 PUT /api/v1/admin/roles/{id}/permisos "/api/v1/admin/roles/$ROL_ID/permisos" "$ADMIN" '{"permisos":["USUARIO_VER","INSCRIPCION_GESTIONAR"]}'
pedir 200 GET /api/v1/admin/roles "/api/v1/admin/roles?q=$ROL" "$ADMIN"
en_listado "$ROL_ID"
pedir 200 GET /api/v1/admin/roles/{id} "/api/v1/admin/roles/$ROL_ID" "$ADMIN"
pedir 200 PUT /api/v1/admin/roles/{id} "/api/v1/admin/roles/$ROL_ID" "$ADMIN" "$(jq -nc --arg r "$ROL" \
    '{nombre: $r, nombreAmigable: "Rol de la prueba de humo (editado)"}')"

echo
echo "Admin: personas"
persona() {
    jq -nc --arg d "$DNI_PER" --arg t "$1" \
        '{nombres: "Prueba", apellidos: "Humo", tipoDoc: "DNI", nroDoc: $d, fechaNacimiento: "1990-05-17", telefono: $t}'
}
pedir 201 POST /api/v1/admin/personas "" "$ADMIN" "$(persona 1100000000)"
PER_ID=$(campo .id)
pedir 200 GET /api/v1/admin/personas "/api/v1/admin/personas?q=$DNI_PER" "$ADMIN"
en_listado "$PER_ID"
pedir 200 GET /api/v1/admin/personas/{id} "/api/v1/admin/personas/$PER_ID" "$ADMIN"
pedir 200 PUT /api/v1/admin/personas/{id} "/api/v1/admin/personas/$PER_ID" "$ADMIN" "$(persona 1122222222)"

echo
echo "Admin: usuarios"
pedir 201 POST /api/v1/admin/usuarios "" "$ADMIN" "$(jq -nc \
    --arg u "$USER_ADM" --arg c "$CLAVE_1" --argjson p "$PER_ID" --argjson r "$ROL_ID" \
    '{username: $u, email: ($u + "@example.com"), passwordTemporal: $c, personaId: $p, roles: [$r]}')"
USR_ID=$(campo .id)
pedir 200 GET /api/v1/admin/usuarios "/api/v1/admin/usuarios?q=$USER_ADM" "$ADMIN"
en_listado "$USR_ID"
pedir 200 GET /api/v1/admin/usuarios/{id} "/api/v1/admin/usuarios/$USR_ID" "$ADMIN"
pedir 200 PUT /api/v1/admin/usuarios/{id} "/api/v1/admin/usuarios/$USR_ID" "$ADMIN" "$(jq -nc \
    --arg u "$USER_ADM" --argjson p "$PER_ID" \
    '{username: $u, email: ($u + "@example.com"), estado: "ACTIVO", personaId: $p, descripcion: "Prueba de humo"}')"
pedir 200 PUT /api/v1/admin/usuarios/{id}/roles "/api/v1/admin/usuarios/$USR_ID/roles" "$ADMIN" "{\"roles\":[$ROL_ID]}"
pedir 204 PUT /api/v1/admin/usuarios/{id}/password "/api/v1/admin/usuarios/$USR_ID/password" "$ADMIN" \
    "$(jq -nc --arg c "$CLAVE_2" '{password: $c}')"

echo
echo "Perfil (con el usuario de prueba)"
pedir 200 POST /api/v1/auth/login "" "" "$(jq -nc --arg u "$USER_ADM" --arg c "$CLAVE_2" '{identificador: $u, password: $c}')"
USUARIO=$(campo .accessToken)
USUARIO_REFRESH=$(campo .refreshToken)
pedir 200 GET /api/v1/me "" "$USUARIO"
# sin permiso especial: cualquier usuario logueado busca jugadores, y se encuentra a sí mismo
pedir 200 GET /api/v1/usuarios "/api/v1/usuarios?q=$USER_ADM" "$USUARIO"
en_listado "$USR_ID"
pedir 400:VALIDACION GET /api/v1/usuarios "/api/v1/usuarios?q=ab" "$USUARIO"
pedir 200 PUT /api/v1/me "" "$USUARIO" \
    '{"nombres":"Prueba","apellidos":"Humo","fechaNacimiento":"1990-05-17","domicilioPostal":"Calle Falsa 123","telefono":"1133333333"}'
pedir 200 POST /api/v1/auth/refresh "" "" "$(jq -nc --arg t "$USUARIO_REFRESH" '{refreshToken: $t}')"
USUARIO=$(campo .accessToken)
USUARIO_REFRESH=$(campo .refreshToken)

echo
echo "Billetera"
pedir 401 GET /api/v1/billetera
pedir 200 GET /api/v1/billetera "" "$USUARIO"
[[ $(campo .saldoDisponible) == "0" || $(campo .saldoDisponible) == "0.00" ]] \
    || { echo "    ✗ el saldoDisponible inicial no es cero: $(campo .saldoDisponible)"; exit 1; }
[[ $(campo .estado) == "ACTIVA" ]] \
    || { echo "    ✗ el estado de la billetera no es ACTIVA: $(campo .estado)"; exit 1; }
pedir 200 GET /api/v1/billetera/movimientos "/api/v1/billetera/movimientos?page=0&size=20" "$USUARIO"
# POST /cargas se prueba con 401 y 400 (no con 201) porque una carga exitosa escribe en auditoria,
# y esa tabla no admite DELETE, lo que impediría la limpieza final del usuario de prueba.
pedir 401 POST /api/v1/billetera/cargas "" "" '{"monto":100.00}'
pedir 400:VALIDACION POST /api/v1/billetera/cargas "" "$USUARIO" '{"monto":0.00}'
pedir 401 GET /api/v1/billetera/cuentas
pedir 200 GET /api/v1/billetera/cuentas "" "$USUARIO"
pedir 401 POST /api/v1/billetera/cuentas "" "" '{"tipo":"CBU","valor":"2850590940090418135201","titular":"Prueba","cuitCuil":"20123456789"}'
pedir 400:VALIDACION POST /api/v1/billetera/cuentas "" "$USUARIO" '{"tipo":"CBU","valor":"invalido","titular":"","cuitCuil":""}'
pedir 401 DELETE /api/v1/billetera/cuentas/{id} "/api/v1/billetera/cuentas/0"
pedir 404:CUENTA_BANCARIA_NO_ENCONTRADA DELETE /api/v1/billetera/cuentas/{id} "/api/v1/billetera/cuentas/0" "$USUARIO"
pedir 401 POST /api/v1/billetera/retiros "" "" '{"cuentaId":1,"monto":1000.00}'
pedir 400:VALIDACION POST /api/v1/billetera/retiros "" "$USUARIO" '{"cuentaId":1,"monto":0.00}'
pedir 400:VALIDACION POST /api/v1/billetera/retiros "" "$USUARIO" '{"monto":1000.00}'

echo
echo "Inscripciones (en torneos y equipos cargados por SQL: todavía no hay API para crearlos)"
TORNEO_ID=$(sql <<SQL
INSERT INTO torneo (organizador_id, nombre, reglamento_url, disciplina, formato, modalidad, tipo_participante,
                    cupo_maximo, cupo_minimo, valor_inscripcion, pct_pozo_competidores, pct_premio_rifa,
                    cierre_inscripcion_en, fecha_inicio, estado)
SELECT id, '$CORRIDA', 'https://example.com/reglamento', 'Ajedrez', 'ELIMINACION_DIRECTA', 'ONLINE', 'INDIVIDUAL',
       8, 2, 0, 50, 10, now() + interval '1 day', now() + interval '7 days', 'INSCRIPCION_ABIERTA'
FROM usuario WHERE username = '$ADMIN_USER'
RETURNING id;
SQL
)
[[ $TORNEO_ID =~ ^[0-9]+$ ]] || { echo "    ✗ no se pudo cargar el torneo de la prueba"; exit 1; }
pedir 404:TORNEO_NO_ENCONTRADO POST /api/v1/torneos/{id}/inscripciones "/api/v1/torneos/0/inscripciones" "$USUARIO"
# las objeciones del torneo las ve el organizador o un árbitro con permiso para resolverlas
pedir 404:TORNEO_NO_ENCONTRADO GET /api/v1/torneos/{id}/objeciones "/api/v1/torneos/0/objeciones" "$USUARIO"
pedir 403:SIN_PERMISO GET /api/v1/torneos/{id}/objeciones "/api/v1/torneos/$TORNEO_ID/objeciones" "$USUARIO"
pedir 404:PARTIDO_NO_ENCONTRADO GET /api/v1/partidos/{id}/objecion "/api/v1/partidos/0/objecion" "$USUARIO"
# la programación del partido y la ventana de check-in son del organizador del torneo
pedir 404:PARTIDO_NO_ENCONTRADO PUT /api/v1/partidos/{id}/programacion "/api/v1/partidos/0/programacion" "$USUARIO" \
    '{"fechaProgramada":"2031-03-10T18:00:00Z"}'
pedir 403:SIN_PERMISO PUT /api/v1/torneos/{id}/checkin "/api/v1/torneos/0/checkin" "$USUARIO" '{"minAntes":30,"duracion":20}'
# el check-in lo ve cualquiera con sesión y lo hace el capitán de cada lado
pedir 404:PARTIDO_NO_ENCONTRADO GET /api/v1/partidos/{id}/checkin "/api/v1/partidos/0/checkin" "$USUARIO"
pedir 404:PARTIDO_NO_ENCONTRADO POST /api/v1/partidos/{id}/checkin "/api/v1/partidos/0/checkin" "$USUARIO"
# pronósticos de partidos (HU-306, PICA-256)
pedir 200 GET /api/v1/pronosticos/partidos "/api/v1/pronosticos/partidos" "$USUARIO"
pedir 404:PARTIDO_NO_ENCONTRADO PUT /api/v1/partidos/{id}/pronostico "/api/v1/partidos/0/pronostico" "$USUARIO" '{"eleccion":"1"}'
# ranking de pronósticos (HU-307, PICA-258)
pedir 200 GET /api/v1/pronosticos/ranking "/api/v1/pronosticos/ranking" "$USUARIO"
# desglose de la lista sellada de una rifa (HU-407)
pedir 404:RIFA_NO_ENCONTRADA GET /api/v1/rifas/publicas/{id}/lista-sellada "/api/v1/rifas/publicas/0/lista-sellada" ""
# sorteo de una rifa (HU-504, PICA-265)
pedir 200 GET /api/v1/rifas/publicas/sorteadas "/api/v1/rifas/publicas/sorteadas" ""
pedir 404:RIFA_NO_ENCONTRADA GET /api/v1/rifas/publicas/{id}/sorteo "/api/v1/rifas/publicas/0/sorteo" ""
pedir 404:RIFA_NO_ENCONTRADA POST /api/v1/rifas/{id}/sorteo "/api/v1/rifas/0/sorteo" "$ADMIN"
# reclamos de rifa (HU-506, PICA-268)
pedir 404:RIFA_NO_ENCONTRADA POST /api/v1/rifas/{id}/reclamos "/api/v1/rifas/0/reclamos" "$USUARIO" '{"motivo":"Irregularidad en sorteo"}'
# reclamos de rifa en el admin (HU-706, PICA-339)
pedir 403:SIN_PERMISO GET /api/v1/admin/reclamos "/api/v1/admin/reclamos" "$USUARIO"
pedir 200 GET /api/v1/admin/reclamos "/api/v1/admin/reclamos?page=0&size=20" "$ADMIN"
pedir 404:RECLAMO_NO_ENCONTRADO GET /api/v1/admin/reclamos/{id} "/api/v1/admin/reclamos/0" "$ADMIN"
pedir 404:RECLAMO_NO_ENCONTRADO POST /api/v1/admin/reclamos/{id}/resolucion "/api/v1/admin/reclamos/0/resolucion" "$ADMIN" '{"decision":"SIN_FRAUDE","resolucion":"Prueba de humo"}'
# liberación de fondos congelados de un reclamo (HU-707, PICA-341)
pedir 403:SIN_PERMISO POST /api/v1/admin/reclamos/{id}/liberar "/api/v1/admin/reclamos/0/liberar" "$USUARIO"
pedir 404:RECLAMO_NO_ENCONTRADO POST /api/v1/admin/reclamos/{id}/liberar "/api/v1/admin/reclamos/0/liberar" "$ADMIN"
pedir 201 POST /api/v1/torneos/{id}/inscripciones "/api/v1/torneos/$TORNEO_ID/inscripciones" "$USUARIO"


INSCRIPCION_ID=$(campo .id)
pedir 200 GET /api/v1/inscripciones/{id} "/api/v1/inscripciones/$INSCRIPCION_ID" "$USUARIO"
pedir 204 DELETE /api/v1/inscripciones/{id} "/api/v1/inscripciones/$INSCRIPCION_ID" "$USUARIO"
pedir 409:INSCRIPCION_NO_EDITABLE DELETE /api/v1/inscripciones/{id} "/api/v1/inscripciones/$INSCRIPCION_ID" "$USUARIO"
# el torneo de la prueba es gratis: al confirmar queda CONFIRMADA
pedir 201 POST /api/v1/torneos/{id}/inscripciones "/api/v1/torneos/$TORNEO_ID/inscripciones" "$USUARIO"
INSCRIPCION_ID=$(campo .id)
pedir 409:REGLAMENTO_NO_ACEPTADO PUT /api/v1/inscripciones/{id}/confirmar "/api/v1/inscripciones/$INSCRIPCION_ID/confirmar" "$USUARIO" '{"reglamentoAceptado":false}'
pedir 200 PUT /api/v1/inscripciones/{id}/confirmar "/api/v1/inscripciones/$INSCRIPCION_ID/confirmar" "$USUARIO" '{"reglamentoAceptado":true}'
pedir 409:INSCRIPCION_NO_EDITABLE PUT /api/v1/inscripciones/{id}/confirmar "/api/v1/inscripciones/$INSCRIPCION_ID/confirmar" "$USUARIO" '{"reglamentoAceptado":true}'
# un torneo con costo: confirmar la deja pendiente de pago y se paga por la interfaz de cobro simulada
TORNEO_PAGO_ID=$(sql <<SQL
INSERT INTO torneo (organizador_id, nombre, reglamento_url, disciplina, formato, modalidad, tipo_participante,
                    cupo_maximo, cupo_minimo, valor_inscripcion, pct_pozo_competidores, pct_premio_rifa,
                    cierre_inscripcion_en, fecha_inicio, estado)
SELECT id, '$CORRIDA', 'https://example.com/reglamento', 'Ajedrez', 'ELIMINACION_DIRECTA', 'ONLINE', 'INDIVIDUAL',
       8, 2, 1000, 50, 10, now() + interval '1 day', now() + interval '7 days', 'INSCRIPCION_ABIERTA'
FROM usuario WHERE username = '$ADMIN_USER'
RETURNING id;
SQL
)
[[ $TORNEO_PAGO_ID =~ ^[0-9]+$ ]] || { echo "    ✗ no se pudo cargar el torneo con costo de la prueba"; exit 1; }
pedir 201 POST /api/v1/torneos/{id}/inscripciones "/api/v1/torneos/$TORNEO_PAGO_ID/inscripciones" "$USUARIO"
INSCRIPCION_ID=$(campo .id)
pedir 409:INSCRIPCION_NO_EDITABLE GET /api/v1/inscripciones/{id}/resumen-pago "/api/v1/inscripciones/$INSCRIPCION_ID/resumen-pago" "$USUARIO"
pedir 409:INSCRIPCION_NO_EDITABLE POST /api/v1/inscripciones/{id}/pago "/api/v1/inscripciones/$INSCRIPCION_ID/pago" "$USUARIO"
pedir 200 PUT /api/v1/inscripciones/{id}/confirmar "/api/v1/inscripciones/$INSCRIPCION_ID/confirmar" "$USUARIO" '{"reglamentoAceptado":true}'
# reabrir la deja otra vez en borrador y sin el reglamento aceptado: hay que confirmarla de nuevo
pedir 200 PUT /api/v1/inscripciones/{id}/reabrir "/api/v1/inscripciones/$INSCRIPCION_ID/reabrir" "$USUARIO"
pedir 409:INSCRIPCION_NO_EDITABLE PUT /api/v1/inscripciones/{id}/reabrir "/api/v1/inscripciones/$INSCRIPCION_ID/reabrir" "$USUARIO"
pedir 200 PUT /api/v1/inscripciones/{id}/confirmar "/api/v1/inscripciones/$INSCRIPCION_ID/confirmar" "$USUARIO" '{"reglamentoAceptado":true}'
pedir 200 GET /api/v1/inscripciones/{id}/resumen-pago "/api/v1/inscripciones/$INSCRIPCION_ID/resumen-pago" "$USUARIO"
pedir 200 POST /api/v1/inscripciones/{id}/pago "/api/v1/inscripciones/$INSCRIPCION_ID/pago" "$USUARIO"
pedir 200 POST /api/v1/inscripciones/{id}/pago "/api/v1/inscripciones/$INSCRIPCION_ID/pago" "$USUARIO"
pedir 409:INSCRIPCION_NO_EDITABLE GET /api/v1/inscripciones/{id}/resumen-pago "/api/v1/inscripciones/$INSCRIPCION_ID/resumen-pago" "$USUARIO"
# el organizador cierra la inscripción a mano (HU-206): es definitivo y nadie más se inscribe
pedir 200 POST /api/v1/torneos/{id}/cerrar-inscripcion "/api/v1/torneos/$TORNEO_PAGO_ID/cerrar-inscripcion" "$ADMIN"
pedir 409:INSCRIPCION_NO_ABIERTA POST /api/v1/torneos/{id}/cerrar-inscripcion "/api/v1/torneos/$TORNEO_PAGO_ID/cerrar-inscripcion" "$ADMIN"
pedir 409:INSCRIPCION_NO_ABIERTA POST /api/v1/torneos/{id}/inscripciones "/api/v1/torneos/$TORNEO_PAGO_ID/inscripciones" "$USUARIO"
# el organizador ve la lista de su torneo, con la inscripción pagada
pedir 200 GET /api/v1/torneos/{id}/inscripciones "/api/v1/torneos/$TORNEO_PAGO_ID/inscripciones?estado=CONFIRMADA" "$ADMIN"
en_listado "$INSCRIPCION_ID"
# un torneo por equipos y un equipo del usuario de prueba (tampoco hay API de equipos): borrador, edición,
# confirmación y pago. El torneo pide una nómina de 2 a 4 jugadores y el usuario de prueba está solo.
TORNEO_EQUIPO_ID=$(sql <<SQL
INSERT INTO torneo (organizador_id, nombre, reglamento_url, disciplina, formato, modalidad, tipo_participante,
                    cupo_maximo, cupo_minimo, tamanio_equipo, nomina_maxima, valor_inscripcion,
                    pct_pozo_competidores, pct_premio_rifa, cierre_inscripcion_en, fecha_inicio, estado)
SELECT id, '$CORRIDA', 'https://example.com/reglamento', 'Fútbol 5', 'ELIMINACION_DIRECTA', 'PRESENCIAL', 'EQUIPO',
       8, 2, 2, 4, 1000, 50, 10, now() + interval '1 day', now() + interval '7 days', 'INSCRIPCION_ABIERTA'
FROM usuario WHERE username = '$ADMIN_USER'
RETURNING id;
SQL
)
[[ $TORNEO_EQUIPO_ID =~ ^[0-9]+$ ]] || { echo "    ✗ no se pudo cargar el torneo por equipos de la prueba"; exit 1; }
EQUIPO_ID=$(sql <<SQL
WITH e AS (INSERT INTO equipo (capitan_id, nombre) VALUES ($USR_ID, '$CORRIDA') RETURNING id),
     i AS (INSERT INTO usuario_equipo (usuario_id, equipo_id) SELECT $USR_ID, id FROM e)
SELECT id FROM e;
SQL
)
[[ $EQUIPO_ID =~ ^[0-9]+$ ]] || { echo "    ✗ no se pudo cargar el equipo de la prueba"; exit 1; }
SALE_ID=$(sql <<SQL
WITH p AS (INSERT INTO persona (nombres, apellidos) VALUES ('Sale', 'Humo') RETURNING id)
INSERT INTO usuario (username, email, estado, email_verificado, persona_id)
SELECT '$CORRIDA-sale', '$CORRIDA-sale@example.com', 'ACTIVO', true, id FROM p
RETURNING id;
SQL
)
ENTRA_ID=$(sql <<SQL
WITH p AS (INSERT INTO persona (nombres, apellidos) VALUES ('Entra', 'Humo') RETURNING id)
INSERT INTO usuario (username, email, estado, email_verificado, persona_id)
SELECT '$CORRIDA-entra', '$CORRIDA-entra@example.com', 'ACTIVO', true, id FROM p
RETURNING id;
SQL
)
[[ $SALE_ID =~ ^[0-9]+$ && $ENTRA_ID =~ ^[0-9]+$ ]] || { echo "    ✗ no se pudieron cargar los jugadores de reemplazo"; exit 1; }
sql <<SQL >/dev/null
INSERT INTO usuario_equipo (usuario_id, equipo_id) VALUES ($SALE_ID, $EQUIPO_ID);
SQL
pedir 200 GET /api/v1/equipos/mios "/api/v1/equipos/mios" "$USUARIO"
en_listado "$EQUIPO_ID"
pedir 400:VALIDACION POST /api/v1/torneos/{id}/inscripciones "/api/v1/torneos/$TORNEO_EQUIPO_ID/inscripciones" "$USUARIO"
pedir 404:EQUIPO_NO_ENCONTRADO POST /api/v1/torneos/{id}/inscripciones "/api/v1/torneos/$TORNEO_EQUIPO_ID/inscripciones" "$USUARIO" '{"equipoId":0,"nomina":[]}'
pedir 201 POST /api/v1/torneos/{id}/inscripciones "/api/v1/torneos/$TORNEO_EQUIPO_ID/inscripciones" "$USUARIO" \
    "$(jq -nc --argjson e "$EQUIPO_ID" --argjson s "$SALE_ID" '{equipoId: $e, nomina: [$s]}')"
INSCRIPCION_ID=$(campo .id)
pedir 200 GET /api/v1/inscripciones/{id} "/api/v1/inscripciones/$INSCRIPCION_ID" "$USUARIO"
pedir 200 PUT /api/v1/inscripciones/{id} "/api/v1/inscripciones/$INSCRIPCION_ID" "$USUARIO" \
    "$(jq -nc --arg n "$CORRIDA nuevo" '{nombreEquipoNuevo: $n, nomina: []}')"
pedir 404:EQUIPO_NO_ENCONTRADO PUT /api/v1/inscripciones/{id} "/api/v1/inscripciones/$INSCRIPCION_ID" "$USUARIO" '{"equipoId":0,"nomina":[]}'
pedir 204 DELETE /api/v1/inscripciones/{id} "/api/v1/inscripciones/$INSCRIPCION_ID" "$USUARIO"
# el equipo de una inscripción cancelada no vuelve a inscribirse en el torneo: se arma otro borrador con uno nuevo
pedir 201 POST /api/v1/torneos/{id}/inscripciones "/api/v1/torneos/$TORNEO_EQUIPO_ID/inscripciones" "$USUARIO" \
    "$(jq -nc --arg n "$CORRIDA dos" '{nombreEquipoNuevo: $n, nomina: []}')"
INSCRIPCION_ID=$(campo .id)
pedir 409:NOMINA_INVALIDA PUT /api/v1/inscripciones/{id}/confirmar "/api/v1/inscripciones/$INSCRIPCION_ID/confirmar" "$USUARIO" '{"reglamentoAceptado":true}'
EQUIPO_ID=$(campo .equipo.id)
pedir 200 PUT /api/v1/inscripciones/{id} "/api/v1/inscripciones/$INSCRIPCION_ID" "$USUARIO" \
    "$(jq -nc --argjson e "$EQUIPO_ID" --argjson s "$SALE_ID" '{equipoId: $e, nomina: [$s]}')"
# el que sumó el capitán queda invitado: hasta que acepte no se confirma
pedir 409:NOMINA_PENDIENTE PUT /api/v1/inscripciones/{id}/confirmar "/api/v1/inscripciones/$INSCRIPCION_ID/confirmar" "$USUARIO" '{"reglamentoAceptado":true}'
pedir 404:INVITACION_NO_ENCONTRADA PUT /api/v1/inscripciones/{id}/invitacion "/api/v1/inscripciones/$INSCRIPCION_ID/invitacion" "$USUARIO"
pedir 404:INVITACION_NO_ENCONTRADA DELETE /api/v1/inscripciones/{id}/invitacion "/api/v1/inscripciones/$INSCRIPCION_ID/invitacion" "$USUARIO"
# el invitado se cargó por SQL y no tiene sesión: acepta por la base
sql <<SQL >/dev/null
UPDATE nomina SET aceptada_en = now() WHERE inscripcion_id = $INSCRIPCION_ID;
SQL
pedir 200 PUT /api/v1/inscripciones/{id}/confirmar "/api/v1/inscripciones/$INSCRIPCION_ID/confirmar" "$USUARIO" '{"reglamentoAceptado":true}'
pedir 200 GET /api/v1/inscripciones/{id}/resumen-pago "/api/v1/inscripciones/$INSCRIPCION_ID/resumen-pago" "$USUARIO"
pedir 200 POST /api/v1/inscripciones/{id}/pago "/api/v1/inscripciones/$INSCRIPCION_ID/pago" "$USUARIO"
pedir 200 POST /api/v1/inscripciones/{id}/reemplazos "/api/v1/inscripciones/$INSCRIPCION_ID/reemplazos" "$USUARIO" \
    "$(jq -nc --argjson s "$SALE_ID" --argjson e "$ENTRA_ID" '{saleUsuarioId: $s, entraUsuarioId: $e}')"
pedir 200 GET /api/v1/inscripciones/{id}/reemplazos "/api/v1/inscripciones/$INSCRIPCION_ID/reemplazos" "$USUARIO"
pedir 200 GET /api/v1/inscripciones/mias "/api/v1/inscripciones/mias" "$USUARIO"
en_listado "$INSCRIPCION_ID"
pedir 200 GET /api/v1/inscripciones/mias "/api/v1/inscripciones/mias?torneoId=$TORNEO_EQUIPO_ID" "$USUARIO"
en_listado "$INSCRIPCION_ID"
# cierra todas sus sesiones: después de esto su access ya no sirve
pedir 204 PUT /api/v1/me/password "" "$USUARIO" "$(jq -nc --arg a "$CLAVE_2" --arg n "$CLAVE_3" \
    '{passwordActual: $a, passwordNueva: $n}')"
pedir 204 POST /api/v1/auth/logout "" "" "$(jq -nc --arg t "$USUARIO_REFRESH" '{refreshToken: $t}')"

echo
echo "Bajas y reactivaciones"
pedir 204 DELETE /api/v1/admin/usuarios/{id} "/api/v1/admin/usuarios/$USR_ID" "$ADMIN"
pedir 200 POST /api/v1/admin/usuarios/{id}/reactivar "/api/v1/admin/usuarios/$USR_ID/reactivar" "$ADMIN"
pedir 204 DELETE /api/v1/admin/usuarios/{id} "/api/v1/admin/usuarios/$USR_ID" "$ADMIN"
pedir 204 DELETE /api/v1/admin/personas/{id} "/api/v1/admin/personas/$PER_ID" "$ADMIN"
pedir 200 POST /api/v1/admin/personas/{id}/reactivar "/api/v1/admin/personas/$PER_ID/reactivar" "$ADMIN"
pedir 204 DELETE /api/v1/admin/roles/{id} "/api/v1/admin/roles/$ROL_ID" "$ADMIN"
pedir 200 POST /api/v1/admin/roles/{id}/reactivar "/api/v1/admin/roles/$ROL_ID/reactivar" "$ADMIN"
pedir 204 POST /api/v1/auth/logout "" "" "$(jq -nc --arg t "$ADMIN_REFRESH" '{refreshToken: $t}')"

# --- Cobertura: cada operación del contrato tiene que haber pasado por pedir ----------------------

mapfile -t OPERACIONES < <(awk '
    /^paths:/ { en_paths = 1; next }
    /^[^ #]/ { en_paths = 0 }
    en_paths && /^  \/[^ ]*:$/ { ruta = $1; sub(/:$/, "", ruta) }
    en_paths && /^    (get|post|put|delete|patch):/ { metodo = $1; sub(/:$/, "", metodo); print toupper(metodo) " " ruta }
' "$CONTRATO")
declare -A EN_CONTRATO=()
faltan=()
for operacion in "${OPERACIONES[@]}"; do
    EN_CONTRATO[$operacion]=1
    [[ -n ${PROBADAS[$operacion]:-} ]] || faltan+=("$operacion")
done
sobran=()
for operacion in "${!PROBADAS[@]}"; do
    [[ -n ${EN_CONTRATO[$operacion]:-} ]] || sobran+=("$operacion")
done

echo
echo "Contrato: $(( ${#OPERACIONES[@]} - ${#faltan[@]} ))/${#OPERACIONES[@]} operaciones"
for operacion in "${faltan[@]}"; do echo "  ✗ sin probar: $operacion"; done
for operacion in "${sobran[@]}"; do echo "  ✗ probada pero no está en el contrato: $operacion"; done
(( ${#faltan[@]} == 0 && ${#sobran[@]} == 0 )) || exit 1
