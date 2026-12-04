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

## La demo (PICA-519)

Con PICA levantado (`levantar.sh`), cuatro terminales y el navegador. `demo.sh` tiene un comando por paso.

| Terminal | Comando | Qué muestra |
|---|---|---|
| 1 | `./demo.sh grafana` | El tablero «PICA» en http://localhost:3000/d/pica |
| 2 | `./demo.sh estado` | Los pods de la API con su nodo, el HPA de KEDA y los nodos de apps |
| 3 | `./demo.sh sondeo` | Un pedido al catálogo cada 0,2 s y cuántos fallaron |
| 4 | los pasos de abajo | |

1. **Qué hay:** la web en `https://<host>`, con certificado válido. En la terminal 2 se ven dos réplicas de la API, cada una en un nodo, si el cluster tiene dos nodos de apps. Se cuenta qué las deja andar juntas: el tiempo real por Artemis, las tareas con ShedLock, las mismas claves JWT y los archivos en Cloud Storage con Workload Identity.
2. **Escalado:** `./demo.sh carga` (unos 5 minutos).
   - En Grafana suben los pedidos por segundo hasta 120.
   - KEDA pide más réplicas, una cada 15 pedidos/s, y aparecen pods nuevos con su línea en «Pedidos por segundo, por pod».
   - Si no entran en los nodos que hay, el autoscaler de GKE suma uno, hasta 3; tarda 1–2 minutos.
   - Al terminar la carga baja a 2, a los 2–5 minutos.
   - Probado el 04/12: de 2 a 6 réplicas en unos 2 minutos, con un tercer nodo; 34 mil pedidos (~105/s desde una notebook), 0 % de errores y p95 de 475 ms.
3. **Se cae una réplica:** con el sondeo corriendo, `./demo.sh matar`. Kubernetes crea otra y el sondeo sigue sin errores, porque las otras réplicas atienden y el PDB no deja menos de una. El pod viejo termina en `Error`: es el código 143 con el que sale la JVM por el SIGTERM, después de cerrar prolijo.
4. **Deploy en vivo:** `./demo.sh rolling`. Reemplaza las réplicas de a una: la nueva tiene que estar lista antes de bajar una vieja, y la vieja termina los pedidos en curso. El sondeo no tiene que marcar errores, y en «Respuestas por resultado» no aparece SERVER_ERROR.
5. **Tiempo real entre réplicas:** dos navegadores en el mismo torneo (uno en ventana privada). Lo que hace uno le llega al otro aunque cada uno esté conectado a una réplica distinta: el evento pasa por Artemis.
6. **Al terminar:** `./apagar.sh`.

Para que el paso 5 tenga datos: `preparar-demo-final.sh` contra el host (ver arriba), o crear un torneo a mano como admin.
