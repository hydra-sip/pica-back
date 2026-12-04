# PICA en Kubernetes (GKE)

Un segundo ambiente de PICA, aparte de producción (Railway, Vercel y Supabase), en el cluster de GKE del TPI de Distribuidos (`chimera-blockchain`). Sirve para mostrar varias réplicas de la API, escalado automático, deploys sin cortes y observabilidad. Producción no se entera: este ambiente tiene su base, su broker y sus archivos.

![PICA en GKE](diagrama.png)

```
Internet ─► Traefik ×2 (LB, el del TPI) ─┬─ /api, /ws, /oauth2, /.well-known, /actuator/health ─► pica-api ×2-6 ─┬─► pica-db-rw ─► Postgres ×2 (primario y réplica, CloudNativePG)
            pica.<ip>.sslip.io (TLS)      └─ el resto ─► pica-web ×2                                       ├─► artemis ×2 (STOMP, en cluster)
                                                                                                            └─► Cloud Storage (Workload Identity)
            Prometheus ◄─ /actuator/prometheus de cada pod    KEDA ─► escala pica-api por pedidos/s y CPU
```

| Carpeta | Qué es |
|---|---|
| `base/` | Lo común: la API, el front, Postgres (CloudNativePG), Artemis con su certificado, el Ingress y las NetworkPolicies, en el namespace `pica` |
| `local/` | Para kind, con la imagen armada en la máquina |
| `gke/` | Para GKE: Cloud Storage, Workload Identity, certificado, KEDA (`escalado.yaml`) y el PodMonitor |

Los secretos no están en el repo. Los crea `comun.sh` en el namespace (`pica-secretos`) y deja la clave del admin en `.secretos-kind` o `.secretos-gke`, con permisos 600 e ignorados por git.

## Qué usa la API para andar con varias réplicas

- **Tiempo real:** `APP_REALTIME_TIPO=relay`, un ActiveMQ Artemis por STOMP (PICA-514). Un evento publicado en una réplica les llega a los clientes de todas.
- **Tareas programadas:** ShedLock sobre la base (PICA-515). Cada tarea corre en una sola réplica a la vez.
- **Métricas:** `/actuator/prometheus` (PICA-516), que Prometheus lee por dentro. El Ingress no lo publica.
- **Archivos:** `APP_ALMACENAMIENTO_TIPO=gcs` (PICA-517), en un bucket, con el token de la cuenta del pod.
- **JWT:** las mismas claves en todas las réplicas (`pica-secretos`). Si no, un token emitido por una no vale en otra.

## Todo con 2 réplicas o más (PICA-520)

Cada servicio tiene al menos 2 réplicas, repartidas en nodos distintos cuando se puede, y un PDB que no deja bajar las dos a la vez (ni el autoscaler de GKE ni un mantenimiento).

- **Postgres:** un `Cluster` de CloudNativePG con un primario y una réplica, con replicación asíncrona por streaming. Si se cae el primario, el operador promueve la réplica (unos 10 s) y el Service `pica-db-rw`, que es el que usa la API, pasa a apuntarle. El primario viejo vuelve como réplica. Quién es el primario lo guarda Kubernetes (etcd, que ya tiene quórum): por eso alcanzan 2 instancias, sin la votación de 3 de Redis Sentinel o RabbitMQ. La réplica es asíncrona porque con 2 la síncrona frenaría las escrituras si se cae la réplica; en producción irían 3 con confirmación de al menos una.
- **Artemis:** un StatefulSet de 2 brokers en cluster (`--clustered`, conectores estáticos). Los dos atienden y se reenvían los mensajes que tienen suscriptores del otro lado. Si se cae uno, el relay de la API se reconecta al otro por el Service. No guardan nada: son eventos en vivo.
  - **Con TLS (PICA-526):** el STOMP de la API (61613) y el cluster entre brokers (61616) van cifrados. cert-manager arma una CA del namespace y firma el certificado de Artemis (`base/tls-artemis.yaml`); la API confía solo en esa CA. Dura 90 días y cert-manager lo renueva solo, pero Artemis no lo vuelve a leer: después de una renovación, `kubectl -n pica rollout restart statefulset/artemis`.
- **API, web y Traefik:** 2 réplicas o más (la API, hasta 6 con KEDA).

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
- **Wallet:** la carga con la wallet anda sola (mismo `PasarelaCargas` que producción). Para el retiro hace falta la clave del firmante de Railway: `APP_CRIPTO_RETIROS_CLAVE_FIRMANTE` en el entorno antes del primer `levantar.sh`, o después en el Secret `pica-secretos` y `kubectl -n pica rollout restart deployment/pica-api`.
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
5. **Se cae la base:** con el sondeo corriendo, `./demo.sh base`. Borra el primario de Postgres; en unos 10 s la réplica pasa a primario y en «Postgres: quién es el primario» se ve el cambio. Mientras tanto la API no contesta unos 10 s: el sondeo marca un par de errores (probado en GKE: 2 de 50, sin respuesta en 5 s) y sigue solo. El primario viejo vuelve como réplica.
6. **Se cae un broker:** `./demo.sh broker`. La API que estaba conectada a ese broker se reconecta al otro en milisegundos, y el tiempo real sigue andando.
7. **Tiempo real entre réplicas:** dos navegadores en el mismo torneo (uno en ventana privada). Lo que hace uno le llega al otro aunque cada uno esté conectado a una réplica distinta: el evento pasa por Artemis.
8. **Al terminar:** `./apagar.sh`.

Para que el paso 7 tenga datos: `preparar-demo-final.sh` contra el host (ver arriba), o crear un torneo a mano como admin.

## El reloj (PICA-527)

Los nodos de GKE (Container-Optimized OS) sincronizan la hora con el servidor NTP de Google por el metadata server (`metadata.google.internal`). Los contenedores no tienen reloj propio: usan el del nodo, en UTC. Producción no pasa por acá: la hora la manejan Railway y Supabase.

Dónde importa en PICA:

- **JWT:** el access token vence a los 15 minutos (`APP_AUTH_ACCESS_TTL`) y la API lo valida sin tolerancia de reloj. Si una réplica lo emite y otra lo valida, cuenta la diferencia entre los relojes de sus nodos, que con NTP es de milisegundos.
- **Retiro a la wallet:** el permiso vence a la hora (`APP_CRIPTO_RETIROS_VIGENCIA`). El contrato `PasarelaRetiros` lo compara con el `block.timestamp` de Base Sepolia, así que un reloj corrido le acorta o le alarga esa hora al usuario.
- **Sorteos:** la semilla es una ronda de drand (quicknet, una cada 3 s). La ronda sale de una fecha anunciada, no del reloj: la de sorteo en las rifas, y la de cierre más 2 minutos en los grupos (`SorteoGrupos.MARGEN_DEL_CIERRE`). Ese margen está para que la tarea de cierre, que revisa cada 60 s, selle la lista antes de que salga la ronda, y cubre también una diferencia de reloj.
- **Check-in:** la ventana tiene 2 minutos de tolerancia en cada extremo (`APP_PARTIDOS_TOLERANCIA_CHECKIN`), por la diferencia entre el reloj del jugador y el del servidor.
- **Tareas automáticas:** cada 60 s, los cierres de inscripciones y de rifas, los sorteos, las liquidaciones y las devoluciones de retiros vencidos; cada 30 s, las confirmaciones de resultados, las ausencias y los avisos de check-in. La detección de fraude corre a las 3 (cron en UTC, medianoche en Argentina).
- **Entre réplicas:** el candado de ShedLock usa la hora de Postgres (`usingDbTime`), no la de cada réplica. Así, dos réplicas con relojes algo distintos no corren la misma tarea a la vez. La hora de la base es la del primario; después de un failover pasa a ser la del otro nodo, que también sincroniza con NTP.

## Limitaciones

- **Una sola zona** (us-central1-a): si se cae la zona, se cae PICA. Un cluster regional cuesta bastante más.
- **Nodos spot:** GCP puede llevárselos con 30 s de aviso. Los pods se mudan a otro nodo y, si estaba el primario de Postgres, la base hace failover (unos 10 s de errores). Con un solo nodo de apps, la segunda réplica de la web, de Artemis y de Postgres queda `Pending` (la anti-afinidad es obligatoria, PICA-525) hasta que el autoscaler suma otro.
- **Postgres asíncrono:** si el primario muere de golpe, se pueden perder las últimas transacciones que no llegaron a la réplica.
- **Los mismos contratos que producción** en Base Sepolia (`PasarelaCargas` y `PasarelaRetiros`): un retiro en este ambiente gasta los fondos que usa producción.
- **Login con Google:** no anda (el cliente OAuth es el de producción).
- **Grafana:** solo por `port-forward`, no tiene Ingress.
- **Del endurecimiento (PICA-521 a 526),** que está hecho y probado en GKE, quedan estas salvedades:
  - El certificado de Artemis dura 90 días y cert-manager lo renueva, pero Artemis no lo vuelve a leer: hace falta un `rollout restart`.
  - Los nombres del certificado son los de 2 brokers. Con más réplicas de Artemis hay que sumar `artemis-N` en `base/tls-artemis.yaml`.
  - Postgres sale a 443 y 6443 hacia cualquier IP, para hablar con la API de Kubernetes. No está acotado a la IP del control plane.
  - La API sale a 443 hacia cualquier IP pública (Cloud Storage, drand, el RPC de Base Sepolia, Discord): una NetworkPolicy no filtra por nombre de dominio.
  - La IP de kube-dns (10.30.0.10, por NodeLocal DNSCache) está fija en `gke/kustomization.yaml`. Si el cluster se recrea con otro rango de Services, hay que cambiarla.
  - Cambiar la afinidad de Postgres reinicia sus instancias: al aplicar la PICA-525 hubo unos 25 s de errores.
- **En kind** los archivos quedan en el `/tmp` de cada pod: cada réplica ve solo los que subió ella y se pierden al reiniciarla. En GKE van a Cloud Storage.
