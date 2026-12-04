package com.hydra.pica.plataforma_pica.common.config;

import com.hydra.pica.plataforma_pica.common.security.JwtAuthenticationFilter;
import com.hydra.pica.plataforma_pica.common.security.OAuth2LoginHandler;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.web.RequestIdFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.web.cors.CorsConfigurationSource;

import java.nio.charset.StandardCharsets;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.config.http.SessionCreationPolicy;
import com.hydra.pica.plataforma_pica.common.security.HttpCookieOAuth2AuthorizationRequestRepository;

@Configuration
// Habilita @PreAuthorize en los controllers; cada endpoint /admin/** declara su permiso (ver x-permiso en el contrato)
@EnableMethodSecurity
public class SecurityConfig {

    private final CorsConfigurationSource corsConfigurationSource;
    private final ObjectMapper objectMapper;

    public SecurityConfig(CorsConfigurationSource corsConfigurationSource, ObjectMapper objectMapper) {
        this.corsConfigurationSource = corsConfigurationSource;
        this.objectMapper = objectMapper;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtAuthenticationFilter jwtAuthenticationFilter,
            OAuth2LoginHandler oAuth2LoginHandler,
            HttpCookieOAuth2AuthorizationRequestRepository cookieAuthorizationRequestRepository,
            @Autowired(required = false) ClientRegistrationRepository clientRegistrationRepository) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        // Todos los endpoints /auth/** son públicos por contrato; PICA-117 podrá
                        // angostar o quitar este permiso cuando corresponda.
                        .requestMatchers(
                                "/actuator/health",
                                // solo existe si se expone (en GKE, PICA-516); Prometheus lo lee por dentro del cluster
                                "/actuator/prometheus",
                                "/api/v1/auth/**",
                                "/oauth2/**",
                                "/login/oauth2/**",
                                "/.well-known/**",
                                "/ws/**")
                        .permitAll()
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/torneos/resumen",
                                "/api/v1/torneos/slug/*",
                                // el servicio decide: el de un borrador lo ve solo su organizador
                                "/api/v1/torneos/*/reglamento",
                                // el de un torneo publicado (PICA-216)
                                "/api/v1/torneos/*/bracket",
                                // el sorteo de grupos, para el portal de verificación (CR-02)
                                "/api/v1/torneos/*/sorteo-grupos",
                                "/api/v1/torneos/*/grupos",
                                // el historial de reprogramaciones, para la ficha (CR-01)
                                "/api/v1/torneos/*/reprogramaciones",
                                // las rifas para quien compra (PICA-221)
                                "/api/v1/rifas/publicas",
                                "/api/v1/rifas/publicas/*",
                                "/api/v1/rifas/publicas/*/numeros",
                                "/api/v1/rifas/publicas/*/lista-sellada",
                                "/api/v1/rifas/publicas/*/sorteo",
                                "/api/v1/pronosticos/partidos",
                                "/api/v1/pronosticos/ranking",
                                // perfil público del organizador (HU-806)
                                "/api/v1/usuarios/*/perfil-organizador",
                                // perfil público del jugador (HU-801)
                                "/api/v1/usuarios/*/perfil")
                        .permitAll()

                        .anyRequest().authenticated());

        if (clientRegistrationRepository != null) {
            http.oauth2Login(oauth2 -> oauth2
                    .clientRegistrationRepository(clientRegistrationRepository)
                    .authorizationEndpoint(authorization -> authorization
                            .authorizationRequestRepository(cookieAuthorizationRequestRepository))
                    .successHandler(oAuth2LoginHandler)
                    .failureHandler(oAuth2LoginHandler));
        }

        http.exceptionHandling(e -> e
                        .authenticationEntryPoint(authenticationEntryPoint())
                        .accessDeniedHandler(accessDeniedHandler()));

        http.addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    private AuthenticationEntryPoint authenticationEntryPoint() {
        return (request, response, exception) -> {
            CodigoError codigo = codigoAutenticacion(request);
            escribirProblema(
                    response,
                    HttpStatus.UNAUTHORIZED,
                    codigo,
                    detalleAutenticacion(codigo));
        };
    }

    private AccessDeniedHandler accessDeniedHandler() {
        return (request, response, exception) -> escribirProblema(
                response,
                HttpStatus.FORBIDDEN,
                CodigoError.SIN_PERMISO,
                "No tenés permiso para esta operación");
    }

    private CodigoError codigoAutenticacion(HttpServletRequest request) {
        Object jwtError = request.getAttribute(JwtAuthenticationFilter.ATRIBUTO_ERROR);
        return jwtError instanceof CodigoError codigo ? codigo : CodigoError.NO_AUTENTICADO;
    }

    private String detalleAutenticacion(CodigoError codigo) {
        return switch (codigo) {
            case TOKEN_VENCIDO -> "El token de acceso venció";
            case TOKEN_INVALIDO -> "El token de acceso no es válido";
            case SESION_REVOCADA -> "La sesión fue cerrada; hay que volver a iniciarla";
            default -> "Hace falta iniciar sesión";
        };
    }

    private void escribirProblema(
            HttpServletResponse response,
            HttpStatus status,
            CodigoError codigo,
            String detalle) throws java.io.IOException {
        ProblemDetail problemDetail = ProblemDetail.forStatusAndDetail(status, detalle);
        problemDetail.setProperty("codigo", codigo.name());
        RequestIdFilter.agregarA(problemDetail);
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        // sin charset el contenedor escribe ISO-8859-1 y "sesión" llega roto por curl
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getWriter(), problemDetail);
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        // Fuerza 12: lo pide T101-4; 10 (el default) queda corto para 2026
        return new BCryptPasswordEncoder(12);
    }
}
