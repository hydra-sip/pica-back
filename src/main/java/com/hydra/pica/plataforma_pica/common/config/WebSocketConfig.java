package com.hydra.pica.plataforma_pica.common.config;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLParameters;

import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompReactorNettyCodec;
import org.springframework.messaging.tcp.reactor.ReactorNettyTcpClient;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import reactor.netty.tcp.TcpClient;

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
 *
 * Con {@code app.realtime.relay.tls} (PICA-526), la conexión con Artemis va cifrada: el relay confía solo en el
 * certificado firmado por la CA de {@code app.realtime.relay.ca} y comprueba que sea del host al que se conecta.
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
                    .setTcpClient(new ReactorNettyTcpClient<>(cliente -> configurar(cliente, relay),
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

    private static TcpClient configurar(TcpClient cliente, RealtimeProperties.Relay relay) {
        TcpClient destino = cliente.host(relay.host()).port(relay.puerto());
        if (!relay.tls()) {
            return destino;
        }
        SslContext contexto = contextoTls(relay.ca());
        return destino.secure(tls -> tls.sslContext(contexto)
                // que el certificado sea del host al que se conecta, no solo que lo haya firmado la CA
                .handlerConfigurator(handler -> {
                    SSLEngine motor = handler.engine();
                    SSLParameters parametros = motor.getSSLParameters();
                    parametros.setEndpointIdentificationAlgorithm("HTTPS");
                    motor.setSSLParameters(parametros);
                }));
    }

    private static SslContext contextoTls(Resource ca) {
        try (InputStream certificado = ca.getInputStream()) {
            return SslContextBuilder.forClient().trustManager(certificado).build();
        } catch (IOException e) {
            throw new UncheckedIOException("No se pudo leer la CA del relay: " + ca, e);
        }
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
     * @param relay dónde está el Artemis, con qué usuario entra y si va con TLS; solo con {@code relay}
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

        /**
         * @param tls con {@code true}, STOMP sobre TLS (PICA-526); por defecto, sin cifrar
         * @param ca  el certificado de la CA que firma el de Artemis, en PEM ({@code file:} o {@code classpath:});
         *            obligatorio con {@code tls}
         */
        public record Relay(@DefaultValue("localhost") String host, @DefaultValue("61613") int puerto,
                            @DefaultValue("guest") String usuario, @DefaultValue("guest") String clave,
                            @DefaultValue("false") boolean tls, Resource ca) {

            public Relay {
                if (tls && ca == null) {
                    throw new IllegalArgumentException("app.realtime.relay.tls necesita app.realtime.relay.ca");
                }
            }
        }
    }
}
