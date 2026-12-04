# Lo comparten kind.sh y levantar.sh (se carga con «source»).
set -euo pipefail

DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)

paso() { printf '\n\033[1;36m== %s\033[0m\n' "$*"; }

# Los secretos de PICA en el namespace: claves JWT (las mismas en todas las réplicas, si no un token de una no vale
# en otra), la clave de la base, la de Artemis, la inicial del admin y el cliente de Google. Sin GOOGLE_CLIENT_ID y
# GOOGLE_CLIENT_SECRET en el entorno va un relleno: la API arranca y solo no anda el login con Google. Si ya existen no se tocan: la base ya tiene
# esa clave. Con APP_CRIPTO_RETIROS_CLAVE_FIRMANTE en el entorno (la de Railway), anda el retiro a la wallet.
# Una copia queda en $1 (600, fuera del repo) para entrar como admin y correr preparar-demo-final.sh.
secretos() {
  local copia=$1
  kubectl get namespace pica >/dev/null 2>&1 || kubectl create namespace pica >/dev/null
  if kubectl -n pica get secret pica-secretos >/dev/null 2>&1; then
    echo "   pica-secretos ya existe: no se toca"
    return
  fi
  local tmp; tmp=$(mktemp -d); trap 'rm -rf "$tmp"' RETURN
  openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$tmp/privada.pem" 2>/dev/null
  openssl pkey -in "$tmp/privada.pem" -pubout -out "$tmp/publica.pem"
  local base artemis admin
  base=$(openssl rand -hex 16); artemis=$(openssl rand -hex 16); admin="Pica$(openssl rand -hex 8)7"
  kubectl -n pica create secret generic pica-secretos \
    --from-file=JWT_PRIVATE_KEY="$tmp/privada.pem" --from-file=JWT_PUBLIC_KEY="$tmp/publica.pem" \
    --from-literal=SPRING_DATASOURCE_PASSWORD="$base" --from-literal=APP_REALTIME_RELAY_CLAVE="$artemis" \
    --from-literal=ADMIN_INITIAL_PASSWORD="$admin" \
    --from-literal=GOOGLE_CLIENT_ID="${GOOGLE_CLIENT_ID:-sin-login-con-google}" \
    --from-literal=GOOGLE_CLIENT_SECRET="${GOOGLE_CLIENT_SECRET:-sin-login-con-google}" \
    ${APP_CRIPTO_RETIROS_CLAVE_FIRMANTE:+--from-literal=APP_CRIPTO_RETIROS_CLAVE_FIRMANTE="$APP_CRIPTO_RETIROS_CLAVE_FIRMANTE"} >/dev/null
  ( umask 077; printf 'export PICA_ADMIN_PASSWORD=%q\n' "$admin" > "$copia" )
  echo "   pica-secretos creado; la clave del admin quedó en $copia"
}

# El operador de CloudNativePG (PICA-520), el que arma y cuida la base replicada
CNPG_VERSION=0.29.2   # chart; operador 1.30.2
operador_postgres() {
  helm repo add cnpg https://cloudnative-pg.github.io/charts >/dev/null 2>&1 || true
  helm repo update cnpg >/dev/null
  helm upgrade --install cnpg cnpg/cloudnative-pg --version $CNPG_VERSION -n cnpg-system --create-namespace \
    --wait >/dev/null
}

# El usuario de la API en la base, como lo pide CloudNativePG (basic-auth), con la clave de pica-secretos
usuario_base() {
  kubectl -n pica get secret pica-db-usuario >/dev/null 2>&1 && return
  local clave
  clave=$(kubectl -n pica get secret pica-secretos -o jsonpath='{.data.SPRING_DATASOURCE_PASSWORD}' | base64 -d)
  kubectl -n pica create secret generic pica-db-usuario --type=kubernetes.io/basic-auth \
    --from-literal=username=pica --from-literal=password="$clave" >/dev/null
  echo "   pica-db-usuario creado"
}

# Espera a que todo el namespace esté listo
esperar() {
  kubectl -n pica wait cluster/pica-db --for=condition=Ready --timeout=8m
  kubectl -n pica rollout status statefulset/artemis --timeout=5m
  kubectl -n pica rollout status deployment/pica-api --timeout=8m
  kubectl -n pica rollout status deployment/pica-web --timeout=5m
}
