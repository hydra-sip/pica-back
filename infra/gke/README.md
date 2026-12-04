# PICA en Kubernetes (GKE)

Un segundo ambiente de PICA, aparte de producción (Railway, Vercel y Supabase), en el cluster de GKE del TPI de Distribuidos (`chimera-blockchain`). Sirve para mostrar varias réplicas de la API, escalado automático, deploys sin cortes y observabilidad. Producción no se entera: este ambiente tiene su base, su broker y sus archivos.

```
Internet ─► Traefik (LB, el del TPI) ─┬─ /api, /ws, /oauth2, /.well-known, /actuator/health ─► pica-api ×2-6 ─┬─► postgres
            pica.<ip>.sslip.io (TLS)   └─ el resto ─► pica-web ×2                                       ├─► artemis (STOMP)
                                                                                                         └─► Cloud Storage (Workload Identity)
            Prometheus ◄─ /actuator/prometheus de cada pod    KEDA ─► escala pica-api por pedidos/s y CPU
```

| Carpeta | Qué es |
|---|---|
| `base/` | Lo común: la API, el front, Postgres, Artemis y el Ingress, en el namespace `pica` |
| `local/` | Para kind, con la imagen armada en la máquina |
| `gke/` | Para GKE: Cloud Storage, Workload Identity, certificado, KEDA (`escalado.yaml`) y el PodMonitor |

Los secretos no están en el repo. Los crea `comun.sh` en el namespace (`pica-secretos`) y deja la clave del admin en `.secretos-kind` o `.secretos-gke`, con permisos 600 e ignorados por git.

## Qué usa la API para andar con varias réplicas

- **Tiempo real:** `APP_REALTIME_TIPO=relay`, un ActiveMQ Artemis por STOMP (PICA-514). Un evento publicado en una réplica les llega a los clientes de todas.
- **Tareas programadas:** ShedLock sobre la base (PICA-515). Cada tarea corre en una sola réplica a la vez.
- **Métricas:** `/actuator/prometheus` (PICA-516), que Prometheus lee por dentro. El Ingress no lo publica.
- **Archivos:** `APP_ALMACENAMIENTO_TIPO=gcs` (PICA-517), en un bucket, con el token de la cuenta del pod.
- **JWT:** las mismas claves en todas las réplicas (`pica-secretos`). Si no, un token emitido por una no vale en otra.

## Probar en la máquina (kind, sin costo)

```bash
cd pica-back && docker build -t pica-back:gke-local .   # la imagen, con lo de la rama gke
infra/gke/kind.sh                                         # cluster «pica» (3 nodos), Traefik y PICA en localhost:8090
infra/gke/kind.sh imagen                                  # recargar la imagen después de otro build
infra/gke/kind.sh borrar
```

## GKE

```bash
infra/gke/levantar.sh    # el cluster (si no está), los servicios base que usa PICA, el bucket y PICA (~20 min)
infra/gke/apagar.sh      # borra PICA y, si el TPI no está corriendo, ofrece bajar el cluster
```

- **El cluster** es el del TPI (`pilar3/infra` de `main` de su repo). Si no está levantado, `levantar.sh` lo crea con OpenTofu; necesita el repo del TPI (`TPI_REPO`) y su `tofu` (`TOFU`).
- **Los servicios base** se instalan con los mismos nombres, versiones y valores que su pipeline: Traefik, cert-manager, KEDA y kube-prometheus-stack. Si después se levanta el TPI, sus pipelines los actualizan en vez de chocar.
- **El host** es `pica.<ip-con-guiones>.sslip.io`, que resuelve solo a la IP de Traefik (o `PICA_HOST`). El certificado lo saca cert-manager con el emisor `letsencrypt` del TPI.
- **La imagen** es `ghcr.io/hydra-sip/pica-back:gke`, que publica el CI en cada push a la rama `gke`.
- **Costo:** con 2 nodos spot y el load balancer, unos USD 1,5–2 por día mientras está prendido. Con el cluster bajado, centavos (el bucket del state y las imágenes).
- **El TPI y PICA a la vez:** comparten el cluster, pero la cuota de 8 IPs públicas da para uno solo. Para mostrar el TPI: `kubectl delete namespace pica` y su `tpi-gcp/levantar.sh`.
- **Login con Google:** no anda en este ambiente (el cliente es de producción). Si se cargan `GOOGLE_CLIENT_ID` y `GOOGLE_CLIENT_SECRET` en el entorno antes del primer `levantar.sh`, se usan.
- **Los datos de la demo:** `PICA_API=https://<host> PICA_WEB=https://<host> presentacion/preparar-demo-final.sh`, con la clave del admin de `.secretos-gke`.
