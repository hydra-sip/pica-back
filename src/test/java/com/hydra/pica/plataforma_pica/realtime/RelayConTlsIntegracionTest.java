package com.hydra.pica.plataforma_pica.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Type;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hydra.pica.plataforma_pica.PlataformaPicaApplication;
import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.realtime.dto.EventoTorneoMessage;
import com.hydra.pica.plataforma_pica.realtime.service.RealtimeNotifier;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.MountableFile;

/**
 * El relay con TLS (PICA-526): Artemis solo acepta STOMP cifrado, y dos réplicas de la API se pasan los eventos por
 * él, como en {@link RelayEntreReplicasIntegracionTest}.
 *
 * <p>El certificado es de prueba, para {@code localhost} y {@code 127.0.0.1}, firmado por una CA de prueba
 * (src/test/resources/relay-tls; no sirven para nada más). Se arman así, con la clave de la CA descartada:
 * <pre>
 * openssl req -x509 -newkey rsa:2048 -nodes -days 36500 -subj "/CN=pica-ca-de-prueba" -keyout ca.key -out ca.crt
 * openssl req -newkey rsa:2048 -nodes -subj "/CN=localhost" -keyout broker.key -out broker.csr
 * printf 'subjectAltName=DNS:localhost,IP:127.0.0.1\nextendedKeyUsage=serverAuth\n' > ext.cnf
 * openssl x509 -req -in broker.csr -CA ca.crt -CAkey ca.key -CAcreateserial -days 36500 -extfile ext.cnf -out broker.crt
 * openssl pkcs12 -export -in broker.crt -inkey broker.key -certfile ca.crt -passout pass:pica-de-prueba -out broker.p12
 * </pre>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
class RelayConTlsIntegracionTest {

    private static final String USUARIO_ARTEMIS = "pica";
    private static final String CLAVE_ARTEMIS = "pica-relay";
    private static final String CARPETA_TLS = "/var/lib/artemis-tls";
    private static final String PROPIEDADES = """
            acceptorConfigurations.stomp.params.sslEnabled=true
            acceptorConfigurations.stomp.params.keyStoreType=PKCS12
            acceptorConfigurations.stomp.params.keyStorePath=%1$s/broker.p12
            acceptorConfigurations.stomp.params.keyStorePassword=pica-de-prueba
            """.formatted(CARPETA_TLS);

    @SuppressWarnings("resource")
    private static final GenericContainer<?> ARTEMIS = new GenericContainer<>("apache/activemq-artemis:2.44.0-alpine")
            .withEnv("ARTEMIS_USER", USUARIO_ARTEMIS)
            .withEnv("ARTEMIS_PASSWORD", CLAVE_ARTEMIS)
            .withCopyFileToContainer(MountableFile.forClasspathResource("relay-tls/broker.p12", 0644),
                    CARPETA_TLS + "/broker.p12")
            .withCopyToContainer(Transferable.of(PROPIEDADES, 0644), CARPETA_TLS + "/broker.properties")
            .withCommand("run", "--properties", CARPETA_TLS + "/broker.properties")
            .withExposedPorts(61613)
            .waitingFor(Wait.forLogMessage(".*AMQ221007.*", 1));

    private static ConfigurableApplicationContext replicaB;

    static {
        ARTEMIS.start();
    }

    @DynamicPropertySource
    static void relay(DynamicPropertyRegistry registro) {
        relay().forEach((clave, valor) -> registro.add(clave, () -> valor));
    }

    private static Map<String, Object> relay() {
        return Map.of("app.realtime.tipo", "relay",
                "app.realtime.relay.host", ARTEMIS.getHost(),
                "app.realtime.relay.puerto", ARTEMIS.getMappedPort(61613),
                "app.realtime.relay.usuario", USUARIO_ARTEMIS,
                "app.realtime.relay.clave", CLAVE_ARTEMIS,
                "app.realtime.relay.tls", true,
                "app.realtime.relay.ca", "classpath:relay-tls/ca.crt");
    }

    @LocalServerPort private int puerto;
    @Autowired private HikariDataSource baseDeA;
    @Autowired private ObjectMapper objectMapper;

    private final WebSocketStompClient cliente = new WebSocketStompClient(new StandardWebSocketClient());

    @BeforeEach
    void levantarReplicaB() {
        if (replicaB != null) {
            return;
        }
        Map<String, Object> propiedades = new HashMap<>(relay());
        propiedades.put("server.port", 0);
        propiedades.put("spring.datasource.url", baseDeA.getJdbcUrl());
        propiedades.put("spring.datasource.username", baseDeA.getUsername());
        propiedades.put("spring.datasource.password", baseDeA.getPassword());
        replicaB = new SpringApplicationBuilder(PlataformaPicaApplication.class)
                .profiles("dev")
                .properties(propiedades)
                .run();
    }

    @AfterEach
    void cerrarCliente() {
        cliente.stop();
    }

    @AfterAll
    static void bajarReplicaB() {
        if (replicaB != null) {
            replicaB.close();
            replicaB = null;
        }
    }

    @Test
    @DisplayName("con TLS, lo que publica la réplica B en el topic de un torneo le llega a quien lo sigue desde A")
    void elTopicDeUnTorneoCruzaDeReplicaConTls() throws Exception {
        MappingJackson2MessageConverter conversor = new MappingJackson2MessageConverter();
        conversor.setObjectMapper(objectMapper);
        cliente.setMessageConverter(conversor);
        StompSession sesion = cliente.connectAsync("ws://localhost:" + puerto + "/ws", new WebSocketHttpHeaders(),
                new StompHeaders(), new StompSessionHandlerAdapter() { }).get(10, TimeUnit.SECONDS);
        BlockingQueue<Map<String, Object>> bracket = new LinkedBlockingQueue<>();
        sesion.subscribe("/topic/torneos/4343", new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return Map.class;
            }

            @Override
            @SuppressWarnings("unchecked")
            public void handleFrame(StompHeaders headers, Object payload) {
                bracket.add((Map<String, Object>) payload);
            }
        });
        // el relay registra la suscripción en Artemis en otro hilo
        Thread.sleep(1500);

        replicaB.getBean(RealtimeNotifier.class).publicarTorneo(4343L, new EventoTorneoMessage(
                "ESTADO_CAMBIADO", 4343L, EstadoTorneo.EN_CURSO, null, null, false, null, null));

        assertThat(bracket.poll(5, TimeUnit.SECONDS)).isNotNull().containsEntry("torneoId", 4343);
    }

    @Test
    @DisplayName("Artemis no atiende STOMP sin cifrar")
    void sinTlsNoEntra() throws Exception {
        String respuesta;
        try (Socket socket = new Socket(ARTEMIS.getHost(), ARTEMIS.getMappedPort(61613))) {
            socket.setSoTimeout(5000);
            OutputStream salida = socket.getOutputStream();
            salida.write(("CONNECT\naccept-version:1.2\nhost:/\nlogin:" + USUARIO_ARTEMIS + "\npasscode:"
                    + CLAVE_ARTEMIS + "\n\n\0").getBytes(StandardCharsets.UTF_8));
            salida.flush();
            respuesta = leer(socket.getInputStream());
        }

        assertThat(respuesta).doesNotContain("CONNECTED");
    }

    /** Lo que llegue hasta que el servidor corte o pasen 5 s sin nada. */
    private static String leer(InputStream entrada) {
        StringBuilder leido = new StringBuilder();
        byte[] bloque = new byte[1024];
        try {
            int n;
            while ((n = entrada.read(bloque)) > 0) {
                leido.append(new String(bloque, 0, n, StandardCharsets.ISO_8859_1));
            }
        } catch (IOException cortado) {
            // el servidor cortó o no contestó: es lo esperado
        }
        return leido.toString();
    }
}
