package com.hydra.pica.plataforma_pica.common.almacenamiento;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.hydra.pica.plataforma_pica.common.config.AlmacenamientoConfig.AlmacenamientoProperties;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * En un bucket de Google Cloud Storage (PICA-517), por su API JSON, para la API en GKE con varias réplicas: un archivo
 * subido en una se baja desde otra. El bucket es privado y los archivos los sirve la API, como con Supabase.
 *
 * No hay claves: el token lo da el servidor de metadata del pod, que con Workload Identity es el de la cuenta de
 * servicio de GCP atada a la del pod. Se guarda hasta un minuto antes de que venza. Como en {@link AlmacenSupabase},
 * cualquier respuesta inesperada o falla de red es 502 {@code ALMACENAMIENTO_NO_DISPONIBLE}, con la causa en el log.
 */
@Component
@ConditionalOnProperty(name = "app.almacenamiento.tipo", havingValue = "gcs")
class AlmacenGcs implements AlmacenArchivos {

    private static final Logger log = LoggerFactory.getLogger(AlmacenGcs.class);
    private static final Duration MARGEN = Duration.ofMinutes(1);
    private static final String TOKEN = "/computeMetadata/v1/instance/service-accounts/default/token";

    private final RestClient storage;
    private final RestClient metadata;
    private final String bucket;
    private final Clock clock;
    private Token token;

    AlmacenGcs(AlmacenamientoProperties properties, RestClient.Builder builder, Clock clock) {
        AlmacenamientoProperties.Gcs gcs = properties.gcs();
        if (gcs == null || gcs.bucket() == null || gcs.bucket().isBlank()) {
            throw new IllegalStateException("Con app.almacenamiento.tipo=gcs falta APP_ALMACENAMIENTO_GCS_BUCKET");
        }
        this.storage = builder.clone().baseUrl(gcs.url().replaceAll("/+$", "")).build();
        this.metadata = builder.clone().baseUrl(gcs.metadata().replaceAll("/+$", ""))
                .defaultHeader("Metadata-Flavor", "Google")
                .build();
        this.bucket = gcs.bucket();
        this.clock = clock;
    }

    @Override
    public void guardar(String clave, byte[] contenido, String tipoContenido) {
        llamar("guardar", clave, () -> storage.post()
                .uri("/upload/storage/v1/b/{bucket}/o?uploadType=media&name={clave}", bucket, clave)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .contentType(MediaType.parseMediaType(tipoContenido))
                .body(contenido)
                .retrieve()
                .toBodilessEntity());
    }

    @Override
    public Optional<byte[]> leer(String clave) {
        return llamar("leer", clave, () -> storage.get()
                .uri("/storage/v1/b/{bucket}/o/{clave}?alt=media", bucket, clave)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .exchange((request, response) -> {
                    if (response.getStatusCode().is2xxSuccessful()) {
                        return Optional.of(response.getBody().readAllBytes());
                    }
                    if (response.getStatusCode().value() == 404) {
                        return Optional.empty();
                    }
                    log.error("Cloud Storage respondió {} al leer {}/{}: {}", response.getStatusCode().value(),
                            bucket, clave, new String(response.getBody().readAllBytes()));
                    throw noDisponible("leer");
                }));
    }

    @Override
    public void borrar(String clave) {
        llamar("borrar", clave, () -> storage.delete()
                .uri("/storage/v1/b/{bucket}/o/{clave}", bucket, clave)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .onStatus(status -> status.value() == 404, (request, response) -> { })
                .toBodilessEntity());
    }

    /** El de la cuenta de servicio del pod; se pide de nuevo un minuto antes de que venza. */
    private synchronized String bearer() {
        Instant ahora = Instant.now(clock);
        if (token == null || !ahora.isBefore(token.vence().minus(MARGEN))) {
            RespuestaToken respuesta = metadata.get().uri(TOKEN).retrieve().body(RespuestaToken.class);
            if (respuesta == null || respuesta.accessToken() == null) {
                throw new RestClientException("El servidor de metadata no devolvió un token");
            }
            token = new Token(respuesta.accessToken(), ahora.plusSeconds(respuesta.expiresIn()));
        }
        return "Bearer " + token.valor();
    }

    /** Lo que no sea la respuesta esperada pasa a 502, con lo que dijo Storage (o la metadata) en el log. */
    private <T> T llamar(String accion, String clave, Supplier<T> llamada) {
        try {
            return llamada.get();
        } catch (RestClientResponseException ex) {
            log.error("Cloud Storage respondió {} al {} {}/{}: {}", ex.getStatusCode().value(), accion, bucket, clave,
                    ex.getResponseBodyAsString());
            throw noDisponible(accion);
        } catch (RestClientException ex) {
            log.error("No se pudo conectar con Cloud Storage al {} {}/{}", accion, bucket, clave, ex);
            throw noDisponible(accion);
        }
    }

    private static ApiException noDisponible(String accion) {
        return new ApiException(HttpStatus.BAD_GATEWAY, CodigoError.ALMACENAMIENTO_NO_DISPONIBLE,
                "No se pudo " + accion + " el archivo: el almacenamiento no respondió. Probá de nuevo en un rato");
    }

    private record Token(String valor, Instant vence) {
    }

    private record RespuestaToken(@JsonProperty("access_token") String accessToken,
                                  @JsonProperty("expires_in") long expiresIn) {
    }
}
