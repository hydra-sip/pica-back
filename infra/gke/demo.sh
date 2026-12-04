#!/usr/bin/env bash
# Los pasos de la demo del extra de GKE (PICA-519), con PICA ya levantado (levantar.sh). El guion completo está en
# README.md («La demo»). Cada comando va en su terminal:
#
#   ./demo.sh grafana     el tablero «PICA» en http://localhost:3000 (usuario y clave del Secret grafana-admin)
#   ./demo.sh estado      pods de la API (con su nodo) y lo que pide KEDA, cada 2 segundos
#   ./demo.sh sondeo      un pedido al catálogo cada 0,2 s: cuenta los que fallan (borrar un pod, rolling update)
#   ./demo.sh carga       120 pedidos/s por 4 minutos con k6 (carga/escalado.js): KEDA lleva la API de 2 a 6
#   ./demo.sh matar       borra una réplica de la API: Kubernetes crea otra y el sondeo no ve errores
#   ./demo.sh rolling     un deploy en vivo (rollout restart): reemplaza las réplicas de a una, sin cortes
#   ./demo.sh base        borra el primario de Postgres: CloudNativePG promueve la réplica (PICA-520)
#   ./demo.sh broker      borra un broker de Artemis: el relay de la API se reconecta al otro (PICA-520)
#
# PICA_HOST cambia el host (por defecto, el de gke/ambiente.env). Para kind: PICA_URL=http://localhost:8090
# KUBECONFIG_PICA=.kubeconfig-kind.
source "$(dirname "$0")/comun.sh"

export KUBECONFIG=${KUBECONFIG_PICA:-$DIR/.kubeconfig-gke}
HOST=${PICA_HOST:-$(sed -n 's/^HOST=//p' "$DIR/gke/ambiente.env" 2>/dev/null)}
URL=${PICA_URL:-https://$HOST}
CATALOGO="$URL/api/v1/torneos/resumen?page=0&size=12"

necesita_host() { [ -n "${PICA_URL:-$HOST}" ] || { echo "No sé el host: falta gke/ambiente.env (levantar.sh) o PICA_HOST"; exit 1; }; }

case ${1:-} in
  grafana)
    usuario=$(kubectl -n monitoring get secret grafana-admin -o jsonpath='{.data.admin-user}' | base64 -d)
    clave=$(kubectl -n monitoring get secret grafana-admin -o jsonpath='{.data.admin-password}' | base64 -d)
    echo "Grafana: http://localhost:3000/d/pica  (usuario $usuario, clave $clave). Ctrl+C para cortar."
    kubectl -n monitoring port-forward svc/monitoreo-grafana 3000:80 >/dev/null
    ;;
  estado)
    watch -n 2 -t "kubectl -n pica get pods -l app=pica-api -o custom-columns='POD:.metadata.name,ESTADO:.status.phase,LISTO:.status.containerStatuses[0].ready,REINICIOS:.status.containerStatuses[0].restartCount,NODO:.spec.nodeName' \
      && echo && kubectl -n pica get hpa keda-hpa-pica-api && echo && kubectl get nodes -l nodegroup=apps"
    ;;
  sondeo)
    necesita_host
    echo "Sondeo a $CATALOGO (Ctrl+C para cortar)"
    ok=0; mal=0; n=0
    trap 'echo; echo "Total: $ok bien, $mal con error"; exit 0' INT
    while true; do
      codigo=$(curl -s -o /dev/null -m 5 -w '%{http_code}' "$CATALOGO" || true)
      if [ "$codigo" = 200 ]; then ok=$((ok + 1)); else mal=$((mal + 1)); echo "$(date +%T) error: $codigo"; fi
      n=$((n + 1))
      [ $((n % 25)) -eq 0 ] && echo "$(date +%T) $ok bien, $mal con error"
      sleep 0.2
    done
    ;;
  carga)
    necesita_host
    docker run --rm -u "$(id -u)" -v "$DIR/../../carga:/carga:ro" -e PICA_API="$URL/api/v1" \
      -e PICO="${PICO:-120}" -e SOSTENER="${SOSTENER:-4m}" grafana/k6:1.8.1 run /carga/escalado.js
    ;;
  matar)
    pod=$(kubectl -n pica get pods -l app=pica-api -o jsonpath='{.items[0].metadata.name}')
    echo "Borro $pod: Kubernetes crea otro, y mientras tanto Traefik manda todo a las que quedan"
    kubectl -n pica delete pod "$pod" --wait=false
    kubectl -n pica get pods -l app=pica-api -w
    ;;
  rolling)
    kubectl -n pica rollout restart deployment/pica-api
    kubectl -n pica rollout status deployment/pica-api
    ;;
  base)
    primario=$(kubectl -n pica get cluster pica-db -o jsonpath='{.status.currentPrimary}')
    echo "$(date +%T) borro el primario, $primario"
    kubectl -n pica delete pod "$primario" --wait=false
    until nuevo=$(kubectl -n pica get cluster pica-db -o jsonpath='{.status.currentPrimary}') && [ "$nuevo" != "$primario" ] &&
      [ "$(kubectl -n pica get cluster pica-db -o jsonpath='{.status.phase}')" != "Failing over" ]; do sleep 1; done
    echo "$(date +%T) el primario ahora es $nuevo"
    kubectl -n pica wait cluster/pica-db --for=condition=Ready --timeout=5m >/dev/null
    echo "$(date +%T) $primario volvió como réplica:"
    kubectl -n pica get pods -l cnpg.io/cluster=pica-db -L cnpg.io/instanceRole
    ;;
  broker)
    echo "$(date +%T) borro artemis-0"
    kubectl -n pica delete pod artemis-0 --wait=false
    kubectl -n pica get pods -l app=artemis -w
    ;;
  *)
    sed -n '2,15p' "$0" | sed 's/^# \{0,1\}//'
    exit 1
    ;;
esac
