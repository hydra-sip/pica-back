#!/usr/bin/env bash
# PICA en el cluster de GKE del TPI de Distribuidos (PICA-518), sin las apps del TPI. Cobra mientras está prendido
# (2 nodos spot y el load balancer de Traefik, ~USD 1,5-2/día): bajarlo con ./apagar.sh.
#
#   ./levantar.sh          pide confirmar antes de crear el cluster
#   ./levantar.sh --si     sin preguntar (para correrlo desatendido)
#
# 1. El cluster: si no existe, el módulo pilar3/infra de main del repo del TPI (OpenTofu, el state en su bucket).
# 2. De los servicios base del TPI, solo lo que usa PICA: Traefik, cert-manager, KEDA y Prometheus/Grafana, con
#    los mismos nombres, versiones y valores que su pipeline (si después se levanta el TPI, los actualiza).
# 3. El bucket de archivos y la cuenta de servicio con Workload Identity.
# 4. PICA (gke/), con el host pica.<ip>.sslip.io (o PICA_HOST) y su certificado de Let's Encrypt.
#
# Variables: PICA_HOST, TPI_REPO (default ~/Documentos/Distribuidos/BlockChain-Distribuida),
#            TOFU (default ~/Documentos/Distribuidos/tpi-gcp/bin/tofu).
# Necesita gcloud (con sesión), kubectl, helm, git, openssl y curl.
source "$(dirname "$0")/comun.sh"

P=project-cbf8aae8-a3f0-4ebd-9fd   # chimera-blockchain, el proyecto del TPI
ZONA=us-central1-a
REGION=us-central1
TPI_REPO=${TPI_REPO:-$HOME/Documentos/Distribuidos/BlockChain-Distribuida}
TOFU=${TOFU:-$HOME/Documentos/Distribuidos/tpi-gcp/bin/tofu}
# las del TPI (pilar3-servicios-base.yml)
TRAEFIK_VERSION=42.3.2
CERT_MANAGER_VERSION=v1.21.3
KEDA_VERSION=2.21.0
PROMETHEUS_VERSION=92.13.1
BUCKET=$P-pica-archivos
CUENTA=pica-api@$P.iam.gserviceaccount.com
export KUBECONFIG=$DIR/.kubeconfig-gke
# OpenTofu con el token de gcloud y la cuota en este proyecto: las credenciales por defecto (ADC) pueden tener un
# proyecto de cuota viejo, y entonces el backend contesta «The requested project was not found»
tofu_gcp() { GOOGLE_OAUTH_ACCESS_TOKEN=$(gcloud auth print-access-token) GOOGLE_CLOUD_QUOTA_PROJECT=$P "$@"; }
APROBAR=()
[[ ${1:-} == --si ]] && APROBAR=(-input=false -auto-approve)

for c in gcloud kubectl helm git openssl curl; do command -v $c >/dev/null || { echo "falta $c"; exit 1; }; done
[ -d "$TPI_REPO/.git" ] || { echo "no está el repo del TPI en $TPI_REPO (TPI_REPO)"; exit 1; }

# Siempre lo de main del TPI, aunque el repo local esté en otra rama
TPI=$(mktemp -d); trap 'rm -rf "$TPI"' EXIT
git -C "$TPI_REPO" fetch -q origin main
git -C "$TPI_REPO" archive origin/main pilar2/k8s/monitoreo pilar3/infra pilar3/helm pilar3/k8s/certificados | tar -x -C "$TPI"

paso "1. Cluster «blockchain» en $P"
if [ -z "$(gcloud container clusters list --project $P --filter=name=blockchain --format='value(name)')" ]; then
  [ -x "$TOFU" ] || { echo "falta OpenTofu en $TOFU (TOFU)"; exit 1; }
  echo "   no existe: lo creo con pilar3/infra del TPI (~10 min)"
  (cd "$TPI/pilar3/infra" && tofu_gcp "$TOFU" init -reconfigure -input=false -backend-config="bucket=$P-tfstate" >/dev/null &&
   TF_VAR_proyecto=$P tofu_gcp "$TOFU" apply "${APROBAR[@]}")
else
  echo "   ya existe"
fi
gcloud container clusters get-credentials blockchain --zone $ZONA --project $P >/dev/null
kubectl get nodes

paso "2. Servicios base (los del TPI que usa PICA)"
helm repo add traefik https://traefik.github.io/charts >/dev/null 2>&1 || true
helm repo add kedacore https://kedacore.github.io/charts >/dev/null 2>&1 || true
helm repo add jetstack https://charts.jetstack.io >/dev/null 2>&1 || true
helm repo add prometheus-community https://prometheus-community.github.io/helm-charts >/dev/null 2>&1 || true
helm repo update >/dev/null
# la IP fija «ingreso» del TPI, si existe; si no, una nueva (y el host sslip.io la sigue)
ip_fija=$(gcloud compute addresses describe ingreso --region $REGION --project $P --format='value(address)' 2>/dev/null || true)
helm upgrade --install traefik traefik/traefik --version $TRAEFIK_VERSION -n traefik --create-namespace \
  -f "$TPI/pilar3/helm/traefik.yaml" ${ip_fija:+--set service.spec.loadBalancerIP=$ip_fija} --wait >/dev/null
echo "   Traefik listo"
helm upgrade --install keda kedacore/keda --version $KEDA_VERSION -n keda --create-namespace \
  -f "$TPI/pilar3/helm/keda.yaml" --wait >/dev/null
echo "   KEDA listo"
helm upgrade --install cert-manager jetstack/cert-manager --version $CERT_MANAGER_VERSION -n cert-manager \
  --create-namespace -f "$TPI/pilar3/helm/cert-manager.yaml" --wait >/dev/null
kubectl apply -f "$TPI/pilar3/k8s/certificados/emisores.yaml" >/dev/null
echo "   cert-manager listo"
operador_postgres
echo "   CloudNativePG listo (la base replicada de PICA)"
kubectl create namespace monitoring --dry-run=client -o yaml | kubectl apply -f - >/dev/null
if ! kubectl -n monitoring get secret grafana-admin >/dev/null 2>&1; then
  grafana=$(openssl rand -hex 12)
  kubectl -n monitoring create secret generic grafana-admin --from-literal=admin-user=admin \
    --from-literal=admin-password="$grafana" >/dev/null
  ( umask 077; printf 'export GRAFANA_CLAVE=%q\n' "$grafana" >> "$DIR/.secretos-gke" )
fi
helm upgrade --install monitoreo prometheus-community/kube-prometheus-stack --version $PROMETHEUS_VERSION \
  -n monitoring -f "$TPI/pilar2/k8s/monitoreo/valores-prometheus.yaml" -f "$TPI/pilar3/helm/monitoreo.yaml" \
  --wait --timeout 10m >/dev/null
echo "   Prometheus y Grafana listos"

paso "3. Bucket y cuenta de servicio (Workload Identity)"
gcloud storage buckets describe "gs://$BUCKET" --project $P >/dev/null 2>&1 ||
  gcloud storage buckets create "gs://$BUCKET" --project $P --location $REGION --uniform-bucket-level-access >/dev/null
gcloud iam service-accounts describe "$CUENTA" --project $P >/dev/null 2>&1 ||
  gcloud iam service-accounts create pica-api --project $P --display-name "PICA API (GKE)" >/dev/null
gcloud storage buckets add-iam-policy-binding "gs://$BUCKET" --member "serviceAccount:$CUENTA" \
  --role roles/storage.objectAdmin --project $P >/dev/null
gcloud iam service-accounts add-iam-policy-binding "$CUENTA" --project $P --role roles/iam.workloadIdentityUser \
  --member "serviceAccount:$P.svc.id.goog[pica/pica-api]" >/dev/null
echo "   gs://$BUCKET con $CUENTA"

paso "4. PICA"
ip=""
for _ in $(seq 1 30); do
  ip=$(kubectl -n traefik get svc traefik -o jsonpath='{.status.loadBalancer.ingress[0].ip}' 2>/dev/null || true)
  [ -n "$ip" ] && break; sleep 10
done
[ -n "$ip" ] || { echo "Traefik no tiene IP pública"; exit 1; }
HOST=${PICA_HOST:-pica.${ip//./-}.sslip.io}
printf 'HOST=%s\nBUCKET=%s\nCUENTA=%s\n' "$HOST" "$BUCKET" "$CUENTA" > "$DIR/gke/ambiente.env"
secretos "$DIR/.secretos-gke"
usuario_base
kubectl apply -k "$DIR/gke"
esperar

paso "5. Salud"
for _ in $(seq 1 30); do curl -fsS -m 5 "http://$HOST/actuator/health" >/dev/null 2>&1 && break; sleep 5; done
curl -sS -m 5 "http://$HOST/actuator/health" | head -c 150; echo
kubectl -n pica get pods -o wide

cat <<FIN

Listo. Cobra desde ahora: para bajarlo, $DIR/apagar.sh
  PICA:     https://$HOST   (el certificado tarda un par de minutos; mientras, http://)
  Admin:    admin, con la clave de $DIR/.secretos-gke
  Grafana:  kubectl -n monitoring port-forward svc/monitoreo-grafana 3000:80
  Datos de la demo:  PICA_API=https://$HOST PICA_WEB=https://$HOST presentacion/preparar-demo-final.sh
FIN
