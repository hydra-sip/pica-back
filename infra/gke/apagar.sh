#!/usr/bin/env bash
# Baja PICA del cluster de GKE (PICA-518). Si el TPI no está corriendo, ofrece bajar también el cluster, que es lo
# que cobra. El bucket y la cuenta de servicio quedan (cuestan centavos); con --todo se borran también.
#
#   ./apagar.sh           borra el namespace pica (y el cluster, si confirmás)
#   ./apagar.sh --todo    además el bucket y la cuenta de servicio
source "$(dirname "$0")/comun.sh"

P=project-cbf8aae8-a3f0-4ebd-9fd
ZONA=us-central1-a
TPI_REPO=${TPI_REPO:-$HOME/Documentos/Distribuidos/BlockChain-Distribuida}
TOFU=${TOFU:-$HOME/Documentos/Distribuidos/tpi-gcp/bin/tofu}
export KUBECONFIG=$DIR/.kubeconfig-gke
# OpenTofu con el token de gcloud y la cuota en este proyecto: las credenciales por defecto (ADC) pueden tener un
# proyecto de cuota viejo, y entonces el backend contesta «The requested project was not found»
tofu_gcp() { GOOGLE_OAUTH_ACCESS_TOKEN=$(gcloud auth print-access-token) GOOGLE_CLOUD_QUOTA_PROJECT=$P "$@"; }

if [ -z "$(gcloud container clusters list --project $P --filter=name=blockchain --format='value(name)')" ]; then
  echo "El cluster no está levantado."
else
  gcloud container clusters get-credentials blockchain --zone $ZONA --project $P >/dev/null
  paso "1. Namespace pica (la base de prueba se pierde: se vuelve a cargar con preparar-demo-final.sh)"
  kubectl delete namespace pica --ignore-not-found --wait=true
  rm -f "$DIR/.secretos-gke" "$DIR/gke/ambiente.env"

  paso "2. El cluster"
  if kubectl get namespace blockchain >/dev/null 2>&1; then
    echo "   El TPI está corriendo (namespace blockchain): el cluster queda. Para bajarlo, tpi-gcp/apagar.sh"
  else
    read -rp "   ¿Bajo también el cluster (tofu destroy de pilar3/infra del TPI, 5-10 min)? [s/N] " r
    if [[ $r =~ ^[sS]$ ]]; then
      TPI=$(mktemp -d); trap 'rm -rf "$TPI"' EXIT
      git -C "$TPI_REPO" fetch -q origin main
      git -C "$TPI_REPO" archive origin/main pilar3/infra | tar -x -C "$TPI"
      (cd "$TPI/pilar3/infra" && tofu_gcp "$TOFU" init -reconfigure -input=false -backend-config="bucket=$P-tfstate" >/dev/null &&
       TF_VAR_proyecto=$P tofu_gcp "$TOFU" destroy)
    fi
  fi
fi

if [[ ${1:-} == --todo ]]; then
  paso "3. Bucket y cuenta de servicio"
  gcloud storage rm -r "gs://$P-pica-archivos" --project $P 2>/dev/null || true
  gcloud iam service-accounts delete "pica-api@$P.iam.gserviceaccount.com" --project $P --quiet 2>/dev/null || true
fi

paso "Lo que queda y cobra en $P"
gcloud container clusters list --project $P --format='table(name,status)' 2>/dev/null
gcloud compute forwarding-rules list --project $P --format='table(name,IPAddress)' 2>/dev/null
