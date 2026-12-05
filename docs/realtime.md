# Actualización en Tiempo Real (WebSocket / STOMP) y RNF-TRE-01

Este documento describe la arquitectura, protocolo, eventos y validación de rendimiento en tiempo real del backend de Plataforma PICA (**HU-305** y **RNF-TRE-01**).

---

## 1. Objetivos

1. **HU-305 (Actualización en tiempo real de bracket, pozo y estado):**
   - Reflejar el avance del bracket y ganadores sin recarga de página.
   - Reflejar incrementos del pozo del torneo en tiempo real tras compras de rifas.
   - Reflejar cambios de estado del torneo (ej. de `EN_CURSO` a `FINALIZADO`).
   - Sincronizar el estado del torneo tras una desconexión o reconexión del cliente.
2. **RNF-TRE-01 (Requisito No Funcional de Rendimiento):**
   - Garantizar que la propagación de eventos a 2 clientes concurrentes tenga un **percentil 95 (p95) de latencia menor o igual a 5 segundos** sobre **100 repeticiones**.

---

## 2. Arquitectura y Protocolo

El backend expone un endpoint WebSocket STOMP sobre SockJS:

- **Endpoint de conexión:** `/ws`
  - Soporta clientes WebSocket nativos y fallback SockJS.
  - Orígenes CORS habilitados según `app.cors.allowed-origins` (`http://localhost:5173`, `http://localhost:3000`, etc.).
  - Acceso público configurado en `SecurityConfig` para permitir el handshake inicial.
- **Broker de mensajería:** Prefijos `/topic` (públicos) y `/queue` (de cada usuario, se piden por `/user`, ver 3.3)
  - In-memory broker (`SimpleBroker`) de Spring Framework para distribución pub/sub concurrente y de ultra baja latencia.
- **Autenticación (HU-808):** opcional, en el frame `CONNECT` con `Authorization: Bearer <accessToken>`. Sin token la
  conexión sigue sirviendo para los `/topic/**` públicos; la cola de notificaciones pide token (ver 3.3).
- **Prefijo de aplicación (destino entrante):** `/app`
  - Enrutamiento hacia métodos `@MessageMapping` y `@SubscribeMapping` de controladores Spring.
  - Es el único destino al que el cliente puede mandar (`SEND`): un `SEND` a `/topic/**`, `/queue/**` o `/user/**`
    responde `ERROR` y cierra la conexión. Esos destinos los publica solo el back.

```
       [ Cliente 1 ]           [ Cliente 2 ]
             ▲                       ▲
             │ (STOMP /ws)           │ (STOMP /ws)
             └───────────┬───────────┘
                         │
                 [ Nginx / balanceador ]
                         │
       ┌─────────────────┴─────────────────┐
       │     Spring Boot WebSocket Broker   │
       │                                   │
       │  /topic/torneos/{id}              │
       │  /topic/rifas/{id}                │
       └─────────────────▲─────────────────┘
                         │
                 [ RealtimeNotifier ]
                         │
             [ RealtimeEventListener ]
           (Spring ApplicationEventBus)
            ▲                        ▲
            │                        │
  [ ResultadoConfirmado ]   [ NumerosVendidos ]
```

---

## 3. Canales (Topics) y Formato de Mensajes

### 3.1. Topic de Torneo: `/topic/torneos/{id}`

Notifica eventos que alteran el desarrollo de un torneo (bracket, estado y pozo acumulado).

#### Payload (`EventoTorneoMessage`):
```json
{
  "tipo": "RESULTADO_CONFIRMADO",
  "torneoId": 101,
  "estado": "EN_CURSO",
  "partidoId": 15,
  "ganadorParticipanteId": 42,
  "torneoFinalizado": false,
  "bracket": {
    "torneoId": 101,
    "seedOriginal": "abc123seed",
    "hashIntegridad": "f0a1b2c3...",
    "version": 7,
    "partidos": [
      {
        "id": 15,
        "ronda": 1,
        "posicion": 1,
        "participanteLocalId": 42,
        "participanteVisitanteId": 18,
        "ganadorId": 42,
        "estado": "FINALIZADO"
      }
    ]
  },
  "pozoActual": 150000.00
}
```

#### Tipos de evento (`tipo`):
- `RESULTADO_CONFIRMADO`: Se confirmó el resultado de un partido y avanzó la llave del bracket.
- `RESULTADO_CARGADO`: Un capitán cargó el resultado (PICA-551): el partido vuelve a pedirse y el rival ve para aceptarlo u objetarlo.
- `CHECKIN_HECHO`: Un lado hizo check-in (PICA-551): la sala de check-in del partido se actualiza y, con los dos presentes, aparece la carga del resultado.
- `RESULTADO_OBJETADO`: Un resultado fue objetado y el bracket volvió a su estado previo.
- `PARTIDO_SIN_PRESENTES`: Al vencer la ventana de check-in no se presentó ninguno de los dos (HU-309): el partido quedó sin fecha o descalificaron a los dos, según el criterio del torneo. Un walkover y un pase directo llegan como `RESULTADO_CONFIRMADO`.
- `ESTADO_CAMBIADO`: Cambió el estado del torneo (ej. `INSCRIPCION_CERRADA` $\to$ `EN_CURSO` $\to$ `FINALIZADO`).
- `TORNEO_REPROGRAMADO`: El organizador cambió las fechas (CR-01): la ficha y la consola vuelven a pedir el torneo y el historial (`GET /torneos/{id}/reprogramaciones`). Si además cambió el estado (en curso → inscripción cerrada), llega también `ESTADO_CAMBIADO`.
- `INSCRIPCION_REINTEGRADA`: Un inscripto se bajó por la nueva fecha (CR-01-3): se liberó un lugar y trae el `pozo` recalculado. La ficha y la consola vuelven a pedir el torneo, las inscripciones y el historial.
- `DESIGNACION_RESPONDIDA`: Un árbitro aceptó o rechazó la designación (PICA-490). No trae quién ni qué respondió: la consola vuelve a pedir `GET /torneos/{id}/arbitros`, que dice si ya hay uno aceptado para sortear.
- `POZO_ACTUALIZADO`: Se incrementó el pozo del torneo: se pagó una inscripción o se vendieron números de una rifa asociada. El pozo es lo cobrado de las inscripciones confirmadas menos los gastos (nunca menos de 0) más el aporte de las rifas; en BORRADOR se estima con el cupo completo.
- `SYNC`: Snapshot completo enviado a un cliente que se reconecta.

#### Versión del bracket (HU-809)

El bracket trae `version`, un número por torneo que sube en la misma transacción de cada cambio de la llave: el sorteo y el re-sorteo, la programación de un partido, el check-in, la carga de un resultado, la objeción, la confirmación (aceptación, plazo vencido, laudo, walkover y pase directo) y el partido sin presentes. Los cambios de estado del torneo y del pozo no la suben. La misma versión viaja en el GET `/torneos/{id}/bracket`, en este tópico y en la sincronización al suscribirse.

Sirve para que el cliente se quede con el bracket más nuevo aunque los mensajes lleguen desordenados (dos confirmaciones casi simultáneas del mismo torneo) y para detectar que se perdió alguno:

- versión menor que la que ya muestra: el mensaje es viejo y se descarta;
- versión mayor en uno: se aplica;
- salto de más de uno: se aplica, porque trae el bracket completo, y además se vuelve a pedir el bracket por GET.

Varios mensajes del mismo commit (un partido sin presentes que termina en un pase directo) pueden llegar con la misma versión y el mismo bracket.

---

### 3.2. Topic de Rifa: `/topic/rifas/{id}`

Notifica ventas de números de una rifa y su acumulado actual.

#### Payload (`EventoRifaMessage`):
```json
{
  "tipo": "NUMEROS_VENDIDOS",
  "rifaId": 55,
  "torneoId": 101,
  "estado": "EN_VENTA",
  "numerosVendidos": [7, 8, 9],
  "totalVendidos": 42,
  "pozoRifa": 21000.00,
  "pozoTorneo": 150000.00
}
```

#### Tipos de evento (`tipo`):
- `NUMEROS_VENDIDOS`: Compra confirmada de uno o más números.
- `NUMEROS_RESERVADOS`: Alguien reservó números (PICA-553): trae los `numeros`, sin decir quién; `cantidadVendidos` y el pozo van en null porque una reserva no los cambia. La grilla de los demás se vuelve a pedir.
- `RESERVA_CANCELADA`: Alguien canceló su reserva (PICA-553) y los números volvieron a estar libres; `numeros` va vacío.
- `ESTADO_CAMBIADO`: Cambio de estado de la rifa (ej. `EN_VENTA` $\to$ `SORTEADA`).
- `SYNC`: Snapshot de la rifa tras suscripción o reconexión.

---

### 3.3. Cola de notificaciones del usuario: `/user/queue/notificaciones` (HU-808)

Cada aviso del centro de notificaciones (rival asignado, check-in abierto, cruce iniciado, reclamo resuelto) le llega
en vivo al usuario al que va dirigido, además de guardarse (GET `/me/notificaciones`) y salir por correo. Lo publica
`NotificacionService` con `RealtimeNotifier.publicarUsuario`, después del commit del evento y en otro hilo.

#### Cómo suscribirse
1. Conectarse a `/ws` mandando el access token en el `CONNECT`:
   ```js
   new Client({ brokerURL, connectHeaders: { Authorization: `Bearer ${accessToken}` } })
   ```
   El token se valida como en HTTP (firma, vencimiento y versión de sesión). Si no vale, el servidor responde `ERROR`
   y cierra la conexión: el front renueva el token y vuelve a conectar.
2. Suscribirse a `/user/queue/notificaciones`. Spring la resuelve a una cola de esa sesión; cada mensaje llega solo a
   las sesiones del usuario destinatario (si tiene la web abierta en dos pestañas, a las dos).

#### Reglas
- Sin token, suscribirse a `/user/**` responde `ERROR` y cierra la conexión.
- Suscribirse directo a `/queue/**` (el nombre ya resuelto de la cola de una sesión) se rechaza siempre.
- Mandar (`SEND`) a `/user/{id}/queue/**` también se rechaza: una notificación la publica solo el back.
- El token se mira al conectar: si vence con la conexión abierta, la cola sigue llegando hasta que se reconecta.

#### Payload (`Notificacion`, el mismo schema del contrato):
```json
{
  "id": 81,
  "tipo": "CHECKIN_ABIERTO",
  "titulo": "Se abrió el check-in de tu cruce",
  "cuerpo": "Confirmá tu presencia antes de las 18:30.",
  "enlace": "/torneos/copa-primavera",
  "datos": { "torneoId": 101, "partidoId": 15 },
  "leidaEn": null,
  "creadaEn": "2026-11-20T21:00:00Z"
}
```

Si el cliente estaba desconectado cuando salió el aviso, no se reenvía por WebSocket: al reconectar pide
GET `/me/notificaciones` (o `leida=false&size=1` para el contador).

---

## 4. Sincronización y Recuperación ante Desconexión

Para cumplir el Criterio 4 de la HU-305 (*"Simular una desconexión momentánea y sincronizar al reconectar"*):

1. **Suscripción directa con snapshot inicial (`@SubscribeMapping`):**
   - Cuando un cliente se suscribe a `/app/torneos/{id}`, el servidor le responde inmediatamente en su canal privado con el estado actual del torneo (`SYNC`).
   - Cuando se suscribe a `/app/rifas/{id}`, recibe el snapshot actual de la rifa.
   - Un torneo o una rifa en borrador, dados de baja o que no existen no devuelven nada (ni snapshot ni error): la
     conexión no pide sesión y muestra lo mismo que el HTTP público.
2. **Petición explícita de resincronización (`@MessageMapping`):**
   - El cliente puede enviar un frame a `/app/torneos/{id}/sync` o `/app/rifas/{id}/sync` en cualquier momento tras reconectar la conexión de red.

---

## 5. Prueba de Rendimiento RNF-TRE-01

### 5.1. Definición del Requisito
- **Concurrencia:** Mínimo 2 clientes conectados simultáneamente.
- **Muestreo:** 100 repeticiones consecutivas de eventos.
- **Umbral de Aceptación:** $p95 \le 5{,}0\text{ s}$ ($5000\text{ ms}$).

### 5.2. Ejecución de la Prueba

Podés ejecutar la prueba en cualquier momento mediante el script automatizado:

```bash
./scripts/probar-rnf-tre-01.sh
```

O directamente mediante Maven:

```bash
mvn test -Dtest=RnfTre01Test
```

### 5.3. Métricas y Resultados Reales Obtenidos

La prueba en [RnfTre01Test.java](file:///home/baiza/Documentos/Programacion/SIP/pica-back/src/test/java/com/hydra/pica/plataforma_pica/realtime/RnfTre01Test.java) evalúa ambos topics (`/topic/torneos/101` y `/topic/rifas/55`) con 2 clientes conectados:

| Métrica | Rifa (`/topic/rifas/55`) | Torneo (`/topic/torneos/101`) | Límite RNF-TRE-01 |
|---|---|---|---|
| **Clientes concurrentes** | 2 | 2 | $\ge 2$ |
| **Repeticiones** | 100 | 100 | 100 |
| **Latencia mínima** | 0.089 ms | 0.072 ms | - |
| **Latencia promedio** | 0.417 ms | 0.148 ms | - |
| **p50 (Mediana)** | 0.118 ms | 0.104 ms | - |
| **p90** | 0.168 ms | 0.127 ms | - |
| **p95** | **0.274 ms** | **0.145 ms** | **$\le$ 5000.0 ms (5.0 s)** |
| **p99** | 0.465 ms | 0.197 ms | - |
| **Latencia máxima** | 28.177 ms | 4.427 ms | - |
| **Veredicto** | **CUMPLE ✓** | **CUMPLE ✓** | **Aprobado** |

*El percentil 95 obtenido (menor a 0.5 milisegundos) se encuentra más de 10.000 veces por debajo del límite de 5 segundos exigido por la cátedra.*

## 6. Varias réplicas: el relay a ActiveMQ Artemis (PICA-514)

Con el broker simple, que es el de siempre, cada réplica de la API tiene su propio broker en memoria: un evento publicado en una no les llega a los clientes conectados a otra. Con `APP_REALTIME_TIPO=relay`, las réplicas usan un **ActiveMQ Artemis** por STOMP (`enableStompBrokerRelay`), y el cliente no cambia nada.

| Variable | Default | Qué es |
|---|---|---|
| `APP_REALTIME_TIPO` | `simple` | `simple` (una réplica) o `relay` |
| `APP_REALTIME_RELAY_HOST` | `localhost` | dónde está Artemis |
| `APP_REALTIME_RELAY_PUERTO` | `61613` | el puerto STOMP |
| `APP_REALTIME_RELAY_USUARIO` / `_CLAVE` | `guest` | el usuario de Artemis |

- **Artemis y no RabbitMQ:** RabbitMQ rechaza las barras después de `/topic/` (`/topic/torneos/5` da `Invalid destination`), así que habría que pasar los destinos del front a puntos. Artemis las acepta, y `/topic/...` funciona como pub/sub.
- **La cola de cada usuario:** `/user/queue/notificaciones` cruza de réplica por dos topics de difusión, `/topic/unresolved-user-destination` y `/topic/simp-user-registry`. Ningún cliente se puede suscribir a ellos, porque solo se aceptan `/topic/torneos/{id}` y `/topic/rifas/{id}`.
- **Dependencia:** el relay usa solo `reactor-netty-core`, con el cliente TCP armado en `WebSocketConfig`. Con `reactor-netty-http`, Spring Boot pasaría a usar Netty como cliente HTTP de los `RestClient`.
- **Prueba:** `RelayEntreReplicasIntegracionTest` levanta dos instancias de la API sobre la misma base y un Artemis con Testcontainers. Lo que publica una réplica le llega al cliente conectado a la otra, en un topic y en la cola de un usuario. Con el broker simple, esos dos casos fallan.
