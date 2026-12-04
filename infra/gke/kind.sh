#!/usr/bin/env bash
# PICA en un cluster local de kind (PICA-518): los mismos manifiestos que en GKE (base/), con la imagen de la API
# armada en la máquina y Traefik en el puerto 8090 (PICA_PUERTO; el 8088 lo usa FleetCore). Para probar sin gastar antes de prender GKE.
#
#   ./kind.sh                 crea el cluster «pica» (si no está) y despliega
#   ./kind.sh imagen          vuelve a cargar pica-back:gke-local y reinicia la API
#   ./kind.sh borrar          borra el cluster
#
# Necesita docker, kind, kubectl, helm y openssl. La imagen: docker build -t pica-back:gke-local . (en pica-back).
source "$(dirname "$0")/comun.sh"

CLUSTER=pica
PUERTO=${PICA_PUERTO:-8090}
TRAEFIK_VERSION=42.3.2   # la del TPI (pilar3-servicios-base.yml)
CERT_MANAGER_VERSION=v1.21.3   # la misma que levantar.sh
export KUBECONFIG=$DIR/.kubeconfig-kind

case ${1:-desplegar} in
  borrar) kind delete cluster --name $CLUSTER; rm -f "$KUBECONFIG" "$DIR/.secretos-kind"; exit 0 ;;
  imagen)
    kind load docker-image pica-back:gke-local --name $CLUSTER
    kubectl -n pica rollout restart deployment/pica-api && kubectl -n pica rollout status deployment/pica-api --timeout=8m
    exit 0 ;;
  desplegar) ;;
  *) sed -n '5,7p' "$0" | sed 's/^# \{0,1\}//' >&2; exit 1 ;;
esac

paso "1. Cluster kind «$CLUSTER» (1 control-plane y 2 nodos: las réplicas de la API van a nodos distintos)"
if ! kind get clusters 2>/dev/null | grep -qx $CLUSTER; then
  kind create cluster --name $CLUSTER --kubeconfig "$KUBECONFIG" --config - <<KIND
kind: Cluster
apiVersion: kind.x-k8s.io/v1alpha4
nodes:
  - role: control-plane
    extraPortMappings:
      - { containerPort: 30080, hostPort: $PUERTO, listenAddress: 127.0.0.1 }
  - role: worker
  - role: worker
KIND
else
  kind export kubeconfig --name $CLUSTER --kubeconfig "$KUBECONFIG"
fi

paso "2. Traefik (NodePort 30080 → localhost:$PUERTO)"
helm repo add traefik https://traefik.github.io/charts >/dev/null 2>&1 || true
helm upgrade --install traefik traefik/traefik --version $TRAEFIK_VERSION -n traefik --create-namespace \
  --set service.spec.type=NodePort --set ports.web.nodePort=30080 --set ingressClass.isDefaultClass=true --wait >/dev/null
echo "   listo"

paso "3. La imagen de la API"
kind load docker-image pica-back:gke-local --name $CLUSTER

paso "4. Secretos, el operador de la base (CloudNativePG) y cert-manager (el TLS de Artemis)"
secretos "$DIR/.secretos-kind"
usuario_base
operador_postgres
echo "   CloudNativePG listo"
helm repo add jetstack https://charts.jetstack.io >/dev/null 2>&1 || true
helm upgrade --install cert-manager jetstack/cert-manager --version $CERT_MANAGER_VERSION -n cert-manager \
  --create-namespace --set crds.enabled=true --wait >/dev/null
echo "   cert-manager listo"

paso "5. PICA (local/)"
kubectl apply -k "$DIR/local"
esperar

paso "6. Salud"
curl -fsS "http://localhost:$PUERTO/actuator/health" | head -c 200; echo
kubectl -n pica get pods -o wide
echo
echo "Listo: http://localhost:$PUERTO (admin: source $DIR/.secretos-kind)"
