package com.hydra.pica.plataforma_pica.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompReactorNettyCodec;
import org.springframework.messaging.tcp.reactor.ReactorNettyTcpClient;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * Configuración de WebSocket con STOMP para actualizaciones en tiempo real (HU-305, T305-1).
 * Habilita broker en /topic (públicos) y /queue (de cada usuario, vía /user), y prefijo de aplicación en /app.
 * Registra el endpoint /ws para clientes WebSocket y SockJS. Quién puede suscribirse a qué lo decide
 * {@link WebSocketSeguridadConfig}.
 *
 * El broker es el simple, en memoria, salvo con {@code app.realtime.tipo=relay} (PICA-514): con varias réplicas, un
 * evento publicado en una tiene que llegar a los clientes conectados a otra, así que va a un ActiveMQ Artemis por
 * STOMP. Artemis y no RabbitMQ: RabbitMQ no acepta barras en el nombre ({@code /topic/torneos/5}) y habría que cambiar
 * los destinos del front. Lo de cada usuario cruza de réplica con los dos topics de difusión, que ningún cliente puede
 * pedir.
 */
@Configuration
@EnableWebSocketMessageBroker
@EnableConfigurationProperties(WebSocketConfig.RealtimeProperties.class)
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    /** Por acá cada réplica le avisa a las demás de un /user/... cuyo usuario no está conectado a ella. */
    public static final String DIFUSION_DESTINOS_DE_USUARIO = "/topic/unresolved-user-destination";
    /** Por acá cada réplica publica qué usuarios tiene conectados. */
    public static final String DIFUSION_REGISTRO_DE_USUARIOS = "/topic/simp-user-registry";

    private final RealtimeProperties propiedades;

    public WebSocketConfig(RealtimeProperties propiedades) {
        this.propiedades = propiedades;
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        if (propiedades.esRelay()) {
            RealtimeProperties.Relay relay = propiedades.relay();
            registry.enableStompBrokerRelay("/topic", "/queue")
                    // el cliente TCP armado acá: el de Spring exige reactor-netty-http, que cambiaría el cliente
                    // HTTP de los RestClient
                    .setTcpClient(new ReactorNettyTcpClient<>(relay.host(), relay.puerto(),
                            new StompReactorNettyCodec()))
                    .setRelayHost(relay.host())
                    .setRelayPort(relay.puerto())
                    .setClientLogin(relay.usuario())
                    .setClientPasscode(relay.clave())
                    .setSystemLogin(relay.usuario())
                    .setSystemPasscode(relay.clave())
                    .setUserDestinationBroadcast(DIFUSION_DESTINOS_DE_USUARIO)
                    .setUserRegistryBroadcast(DIFUSION_REGISTRO_DE_USUARIOS);
        } else {
            registry.enableSimpleBroker("/topic", "/queue");
        }
        registry.setApplicationDestinationPrefixes("/app");
        // HU-808: /user/queue/notificaciones llega solo a las sesiones del usuario
        registry.setUserDestinationPrefix("/user");
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws")
                .setAllowedOriginPatterns("*");
        registry.addEndpoint("/ws")
                .setAllowedOriginPatterns("*")
                .withSockJS();
    }

    /**
     * El broker del tiempo real (PICA-514).
     *
     * @param tipo  {@code simple} (por defecto, una sola réplica) o {@code relay}
     * @param relay dónde está el Artemis y con qué usuario entra; solo con {@code relay}
     */
    @ConfigurationProperties(prefix = "app.realtime")
    public record RealtimeProperties(@DefaultValue("simple") String tipo, @DefaultValue Relay relay) {

        public RealtimeProperties {
            if (!"simple".equals(tipo) && !"relay".equals(tipo)) {
                throw new IllegalArgumentException("app.realtime.tipo es simple o relay, no «" + tipo + "»");
            }
        }

        boolean esRelay() {
            return "relay".equals(tipo);
        }

        public record Relay(@DefaultValue("localhost") String host, @DefaultValue("61613") int puerto,
                            @DefaultValue("guest") String usuario, @DefaultValue("guest") String clave) {
        }
    }
}
