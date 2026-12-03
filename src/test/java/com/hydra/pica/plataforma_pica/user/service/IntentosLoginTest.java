package com.hydra.pica.plataforma_pica.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.hydra.pica.plataforma_pica.common.config.IntentosLoginConfig.IntentosLoginProperties;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.DemasiadosIntentosException;
import com.hydra.pica.plataforma_pica.control.domain.AccionAuditoria;
import com.hydra.pica.plataforma_pica.control.domain.Auditoria;
import com.hydra.pica.plataforma_pica.control.repository.AuditoriaRepository;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * El límite de logins fallidos (RNF-SEG-06): 5 en 15 minutos por identificador escrito. La consulta y el 429 por
 * HTTP están en {@code IntentosLoginIntegracionTest}.
 */
@ExtendWith(MockitoExtension.class)
class IntentosLoginTest {

    private static final Instant AHORA = Instant.parse("2026-11-20T15:00:00Z");
    private static final Instant HACE_15_MINUTOS = AHORA.minus(Duration.ofMinutes(15));

    @Mock private AuditoriaRepository auditoriaRepository;

    private IntentosLogin intentosLogin;

    @BeforeEach
    void preparar() {
        intentosLogin = new IntentosLogin(auditoriaRepository, new IntentosLoginProperties(5, Duration.ofMinutes(15)),
                Clock.fixed(AHORA, ZoneOffset.UTC));
    }

    @Test
    void cuentaPorIdentificadorSinMayusculasAunqueNoExista() {
        when(auditoriaRepository.loginsFallidosDesde("nadie", HACE_15_MINUTOS)).thenReturn(fallidosHace(10, 8, 6, 4, 2));

        assertThatThrownBy(() -> intentosLogin.exigirDisponible("  NADIE ", null))
                .isInstanceOfSatisfying(DemasiadosIntentosException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.DEMASIADOS_INTENTOS);
                });
    }

    @Test
    void conCuatroFallidosEnLaVentanaSePuedeIntentar() {
        when(auditoriaRepository.loginsFallidosDesde("juan", HACE_15_MINUTOS)).thenReturn(fallidosHace(8, 6, 4, 2));

        assertThatCode(() -> intentosLogin.exigirDisponible("juan", null)).doesNotThrowAnyException();
    }

    @Test
    void conCincoFallidosSeEsperaHastaQueElMasViejoSalgaDeLaVentana() {
        when(auditoriaRepository.loginsFallidosDesde("juan", HACE_15_MINUTOS)).thenReturn(fallidosHace(10, 8, 6, 4, 2));

        assertThatThrownBy(() -> intentosLogin.exigirDisponible("juan", null))
                .isInstanceOfSatisfying(DemasiadosIntentosException.class, e -> {
                    // el de hace 10 minutos sale de la ventana de 15 en 5 minutos
                    assertThat(e.getSegundos()).isEqualTo(300);
                    assertThat(e.getPropiedades()).containsEntry("reintentarEnSegundos", 300L);
                });
    }

    @Test
    void unLoginCorrectoDentroDeLaVentanaReiniciaLaCuenta() {
        Usuario juan = usuario(7L);
        Instant ultimoLogin = AHORA.minus(Duration.ofMinutes(3));
        when(auditoriaRepository.ultimoLogin(7L)).thenReturn(ultimoLogin);
        when(auditoriaRepository.loginsFallidosDesde("juan", ultimoLogin)).thenReturn(fallidosHace(2, 1));

        assertThatCode(() -> intentosLogin.exigirDisponible("juan", juan)).doesNotThrowAnyException();
    }

    @Test
    void unLoginCorrectoAnteriorALaVentanaNoCambiaDesdeDondeSeCuenta() {
        Usuario juan = usuario(7L);
        when(auditoriaRepository.ultimoLogin(7L)).thenReturn(AHORA.minus(Duration.ofHours(2)));
        when(auditoriaRepository.loginsFallidosDesde("juan", HACE_15_MINUTOS)).thenReturn(fallidosHace(10, 8, 6, 4, 2));

        assertThatThrownBy(() -> intentosLogin.exigirDisponible("juan", juan))
                .isInstanceOf(DemasiadosIntentosException.class);
    }

    @Test
    void elFallidoQuedaEnLaAuditoriaConElIdentificadorNormalizadoYLaIp() {
        Usuario juan = usuario(7L);

        intentosLogin.registrarFallido(" JUAN@Example.com ", juan, "10.0.0.1");

        ArgumentCaptor<Auditoria> auditoria = ArgumentCaptor.forClass(Auditoria.class);
        verify(auditoriaRepository).save(auditoria.capture());
        assertThat(auditoria.getValue().getAccion()).isEqualTo(AccionAuditoria.LOGIN_FALLIDO);
        assertThat(auditoria.getValue().getEntidad()).isEqualTo("USUARIO");
        assertThat(auditoria.getValue().getEntidadId()).isEqualTo("7");
        assertThat(auditoria.getValue().getIp()).isEqualTo("10.0.0.1");
        assertThat(auditoria.getValue().getDetalle()).isEqualTo(Map.of("identificador", "juan@example.com"));
    }

    private static List<Instant> fallidosHace(int... minutos) {
        return Arrays.stream(minutos).mapToObj(m -> AHORA.minus(Duration.ofMinutes(m))).toList();
    }

    private static Usuario usuario(Long id) {
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", id);
        return usuario;
    }
}
