package com.hydra.pica.plataforma_pica.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Type;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hydra.pica.plataforma_pica.PlataformaPicaApplication;
import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.common.config.WebSocketConfig;
import com.hydra.pica.plataforma_pica.common.security.JwtService;
import com.hydra.pica.plataforma_pica.realtime.dto.EventoTorneoMessage;
import com.hydra.pica.plataforma_pica.realtime.service.RealtimeNotifier;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.PersonaRepository;
import com.hydra.pica.plataforma_pica.user.service.NuevoUsuario;
import com.hydra.pica.plataforma_pica.user.service.UsuarioService;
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
import org.springframework.messaging.simp.stomp.StompCommand;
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

/**
 * El tiempo real con varias réplicas (PICA-514): dos instancias de la API sobre la misma base y el mismo ActiveMQ
 * Artemis. Los clientes se conectan a la réplica A (este contexto) y la réplica B publica: lo que sale de B tiene que
 * llegarles, en el topic de un torneo y en la cola de cada usuario.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
class RelayEntreReplicasIntegracionTest {

    private static final String USUARIO_ARTEMIS = "pica";
    private static final String CLAVE_ARTEMIS = "pica-relay";
    private static final AtomicInteger SECUENCIA = new AtomicInteger();

    @SuppressWarnings("resource")
    private static final GenericContainer<?> ARTEMIS = new GenericContainer<>("apache/activemq-artemis:2.44.0-alpine")
            .withEnv("ARTEMIS_USER", USUARIO_ARTEMIS)
            .withEnv("ARTEMIS_PASSWORD", CLAVE_ARTEMIS)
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
                "app.realtime.relay.clave", CLAVE_ARTEMIS);
    }

    @LocalServerPort private int puerto;
    @Autowired private HikariDataSource baseDeA;
    @Autowired private UsuarioService usuarioService;
    @Autowired private PersonaRepository personaRepository;
    @Autowired private JwtService jwtService;
    @Autowired private ObjectMapper objectMapper;

    private final WebSocketStompClient cliente = new WebSocketStompClient(new StandardWebSocketClient());

    /** La réplica B: la misma app, con la misma base y el mismo Artemis, en otro puerto. */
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
    @DisplayName("lo que publica la réplica B en el topic de un torneo le llega a quien sigue el torneo desde A")
    void elTopicDeUnTorneoCruzaDeReplica() throws Exception {
        Conexion espectador = conectar(null);
        BlockingQueue<Map<String, Object>> bracket = espectador.suscribir("/topic/torneos/4242");
        esperarSuscripciones();

        replicaB.getBean(RealtimeNotifier.class).publicarTorneo(4242L, new EventoTorneoMessage(
                "ESTADO_CAMBIADO", 4242L, EstadoTorneo.EN_CURSO, null, null, false, null, null));

        Map<String, Object> recibido = bracket.poll(5, TimeUnit.SECONDS);
        assertThat(recibido).isNotNull().containsEntry("torneoId", 4242);
    }

    @Test
    @DisplayName("la notificación que manda B le llega al usuario conectado a A, y no a otro")
    void laColaDeUnUsuarioCruzaDeReplica() throws Exception {
        Usuario ana = usuario();
        Usuario beto = usuario();
        BlockingQueue<Map<String, Object>> paraAna = conectar(token(ana)).suscribir("/user/queue/notificaciones");
        BlockingQueue<Map<String, Object>> paraBeto = conectar(token(beto)).suscribir("/user/queue/notificaciones");
        esperarSuscripciones();

        replicaB.getBean(RealtimeNotifier.class).publicarUsuario(ana.getId(),
                Map.of("tipo", "RIVAL_ASIGNADO", "titulo", "Tu rival: Los Halcones"));

        Map<String, Object> recibida = paraAna.poll(10, TimeUnit.SECONDS);
        assertThat(recibida).isNotNull().containsEntry("titulo", "Tu rival: Los Halcones");
        assertThat(paraBeto.poll(1, TimeUnit.SECONDS)).isNull();
    }

    @Test
    @DisplayName("nadie se puede suscribir a los topics de difusión entre réplicas")
    void losTopicsDeDifusionNoSePuedenSeguir() throws Exception {
        for (String difusion : List.of(WebSocketConfig.DIFUSION_DESTINOS_DE_USUARIO,
                WebSocketConfig.DIFUSION_REGISTRO_DE_USUARIOS)) {
            Conexion curioso = conectar(token(usuario()));

            curioso.suscribir(difusion);

            assertThat(curioso.errores.poll(5, TimeUnit.SECONDS)).as(difusion).isNotNull();
        }
    }

    // el relay registra la suscripción en Artemis en otro hilo: sin esta espera el mensaje puede salir antes
    private static void esperarSuscripciones() throws InterruptedException {
        Thread.sleep(1500);
    }

    private Conexion conectar(String token) throws Exception {
        MappingJackson2MessageConverter conversor = new MappingJackson2MessageConverter();
        conversor.setObjectMapper(objectMapper);
        cliente.setMessageConverter(conversor);

        StompHeaders cabeceras = new StompHeaders();
        if (token != null) {
            cabeceras.add("Authorization", "Bearer " + token);
        }
        Conexion conexion = new Conexion();
        conexion.sesion = cliente.connectAsync("ws://localhost:" + puerto + "/ws", new WebSocketHttpHeaders(),
                cabeceras, conexion.manejador).get(10, TimeUnit.SECONDS);
        return conexion;
    }

    private String token(Usuario usuario) {
        return jwtService.generarAccessToken(usuario.getId(), usuario.getUsername(), List.of(), List.of(),
                usuario.getVersionSesion());
    }

    private Usuario usuario() {
        String username = "relay" + SECUENCIA.incrementAndGet();
        Persona persona = new Persona();
        persona.setNombres("Relay");
        persona.setApellidos("Replicas");
        persona.setEstado(EstadoGeneral.ACTIVO);
        persona = personaRepository.save(persona);
        return usuarioService.crear(NuevoUsuario.porAdmin(username, username + "@example.com", "Pica2026", null, null,
                persona.getId(), Set.of()));
    }

    /** Una sesión STOMP y lo que el servidor le contestó con ERROR o al cortarla. */
    private static final class Conexion {

        private final BlockingQueue<Object> errores = new LinkedBlockingQueue<>();
        private StompSession sesion;

        private final StompSessionHandlerAdapter manejador = new StompSessionHandlerAdapter() {
            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                errores.add(payload == null ? StompCommand.ERROR : payload);
            }

            @Override
            public void handleTransportError(StompSession session, Throwable exception) {
                errores.add(exception);
            }
        };

        private BlockingQueue<Map<String, Object>> suscribir(String destino) {
            BlockingQueue<Map<String, Object>> recibidos = new LinkedBlockingQueue<>();
            sesion.subscribe(destino, new StompFrameHandler() {
                @Override
                public Type getPayloadType(StompHeaders headers) {
                    return Map.class;
                }

                @Override
                @SuppressWarnings("unchecked")
                public void handleFrame(StompHeaders headers, Object payload) {
                    recibidos.add((Map<String, Object>) payload);
                }
            });
            return recibidos;
        }
    }
}
