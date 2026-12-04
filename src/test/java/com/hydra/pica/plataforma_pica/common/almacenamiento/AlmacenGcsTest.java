package com.hydra.pica.plataforma_pica.common.almacenamiento;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import com.hydra.pica.plataforma_pica.common.config.AlmacenamientoConfig.AlmacenamientoProperties;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** Los archivos en Cloud Storage (PICA-517): la API JSON con el token de la metadata del pod. */
class AlmacenGcsTest {

    private static final String TOKEN = "http://metadata.test/computeMetadata/v1/instance/service-accounts/default/token";
    private static final String OBJETO = "https://storage.test/storage/v1/b/pica-archivos/o/torneos%2F9%2Freglamento.pdf";
    private static final String SUBIDA = "https://storage.test/upload/storage/v1/b/pica-archivos/o"
            + "?uploadType=media&name=torneos%2F9%2Freglamento.pdf";
    private static final String CLAVE = "torneos/9/reglamento.pdf";

    private final Reloj reloj = new Reloj(Instant.parse("2031-03-10T18:00:00Z"));
    private MockRestServiceServer gcp;
    private AlmacenGcs almacen;

    @BeforeEach
    void preparar() {
        RestClient.Builder builder = RestClient.builder();
        gcp = MockRestServiceServer.bindTo(builder).build();
        almacen = new AlmacenGcs(new AlmacenamientoProperties("gcs", null, null,
                new AlmacenamientoProperties.Gcs("pica-archivos", "https://storage.test/", "http://metadata.test")),
                builder, reloj);
    }

    @Test
    void guardaConElTokenDeLaCuentaDelPod() {
        esperarToken("tok-1", 3600);
        gcp.expect(requestTo(SUBIDA))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer tok-1"))
                .andExpect(header("Content-Type", "application/pdf"))
                .andRespond(withSuccess());

        almacen.guardar(CLAVE, new byte[] {1}, "application/pdf");

        gcp.verify();
    }

    @Test
    void elTokenSeReusaYSePideDeNuevoAntesDeQueVenza() {
        esperarToken("tok-1", 3600);
        gcp.expect(requestTo(OBJETO + "?alt=media")).andExpect(header("Authorization", "Bearer tok-1"))
                .andRespond(withSuccess(new byte[] {7}, MediaType.APPLICATION_PDF));
        gcp.expect(requestTo(OBJETO + "?alt=media")).andExpect(header("Authorization", "Bearer tok-1"))
                .andRespond(withSuccess(new byte[] {7}, MediaType.APPLICATION_PDF));
        esperarToken("tok-2", 3600);
        gcp.expect(requestTo(OBJETO + "?alt=media")).andExpect(header("Authorization", "Bearer tok-2"))
                .andRespond(withSuccess(new byte[] {7}, MediaType.APPLICATION_PDF));

        almacen.leer(CLAVE);
        reloj.avanzar(Duration.ofMinutes(58));   // le quedan 2 minutos: sirve
        almacen.leer(CLAVE);
        reloj.avanzar(Duration.ofMinutes(1));    // le queda 1: se pide otro
        assertThat(almacen.leer(CLAVE)).contains(new byte[] {7});

        gcp.verify();
    }

    @Test
    void unArchivoQueNoExisteEsVacioYBorrarloNoFalla() {
        esperarToken("tok-1", 3600);
        gcp.expect(requestTo(OBJETO + "?alt=media")).andRespond(withStatus(HttpStatus.NOT_FOUND));
        gcp.expect(requestTo(OBJETO)).andExpect(method(HttpMethod.DELETE)).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThat(almacen.leer(CLAVE)).isEmpty();
        almacen.borrar(CLAVE);

        gcp.verify();
    }

    @Test
    void siStorageRechazaEs502() {
        esperarToken("tok-1", 3600);
        gcp.expect(requestTo(SUBIDA)).andRespond(withStatus(HttpStatus.FORBIDDEN)
                .contentType(MediaType.APPLICATION_JSON).body("{\"error\":{\"message\":\"sin permiso\"}}"));

        assertThatThrownBy(() -> almacen.guardar(CLAVE, new byte[] {1}, "application/pdf"))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(ex.getCodigo()).isEqualTo(CodigoError.ALMACENAMIENTO_NO_DISPONIBLE);
                });
    }

    @Test
    void sinLaMetadataTambienEs502() {
        gcp.expect(once(), requestTo(TOKEN)).andRespond(withException(new IOException("sin metadata")));

        assertThatThrownBy(() -> almacen.leer(CLAVE)).isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY));
    }

    @Test
    void sinBucketNoArranca() {
        assertThatThrownBy(() -> new AlmacenGcs(new AlmacenamientoProperties("gcs", null, null,
                new AlmacenamientoProperties.Gcs(" ", "https://storage.test", "http://metadata.test")),
                RestClient.builder(), reloj))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("APP_ALMACENAMIENTO_GCS_BUCKET");
    }

    private void esperarToken(String token, long segundos) {
        gcp.expect(requestTo(TOKEN))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Metadata-Flavor", "Google"))
                .andRespond(withSuccess("{\"access_token\":\"" + token + "\",\"expires_in\":" + segundos
                        + ",\"token_type\":\"Bearer\"}", MediaType.APPLICATION_JSON));
    }

    /** Un reloj que avanza a mano. */
    private static final class Reloj extends Clock {

        private Instant ahora;

        private Reloj(Instant ahora) {
            this.ahora = ahora;
        }

        void avanzar(Duration cuanto) {
            ahora = ahora.plus(cuanto);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return ahora;
        }
    }
}
