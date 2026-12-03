package com.hydra.pica.plataforma_pica.control.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.common.audit.AuditConstants;
import com.hydra.pica.plataforma_pica.common.security.CurrentUserProvider;
import com.hydra.pica.plataforma_pica.control.domain.AccionAuditoria;
import com.hydra.pica.plataforma_pica.control.domain.AlcanceBloqueo;
import com.hydra.pica.plataforma_pica.control.domain.Bloqueo;
import com.hydra.pica.plataforma_pica.control.domain.EntidadAuditoria;
import com.hydra.pica.plataforma_pica.control.repository.BloqueoRepository;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.AuditorAware;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Bloqueos con motivo y fecha de fin (HU-703): cuándo un usuario cuenta como bloqueado, qué queda en la auditoría y a
 * qué estado vuelve al levantarlo. La fila vigente y el update que la cierra están en {@code BloqueoServiceIntegracionTest}.
 */
@ExtendWith(MockitoExtension.class)
class BloqueoServiceTest {

    private static final Instant AHORA = Instant.parse("2026-11-20T15:00:00Z");
    private static final Long ID = 3L;

    @Mock private BloqueoRepository bloqueoRepository;
    @Mock private AuditorAware<String> auditor;
    @Mock private AuditoriaService auditoriaService;
    @Mock private CurrentUserProvider currentUserProvider;

    private BloqueoService servicio;

    @BeforeEach
    void preparar() {
        servicio = new BloqueoService(bloqueoRepository, auditor, auditoriaService, currentUserProvider,
                Clock.fixed(AHORA, ZoneOffset.UTC));
    }

    // --- estaBloqueado -----------------------------------------------------------

    @Test
    void alDesbloquearAlOrganizadorSuTorneoVuelveAInscribir() {
        Usuario activo = usuario(EstadoUsuario.ACTIVO, true);

        boolean bloqueado = servicio.estaBloqueado(activo);

        assertThat(bloqueado).isFalse();
        verifyNoInteractions(bloqueoRepository);
    }

    @Test
    void cuandoVenceElBloqueoSuTorneoVuelveAInscribirAunqueElOrganizadorNoEntre() {
        Usuario organizador = usuario(EstadoUsuario.BLOQUEADO, true);
        vigente(AHORA.minus(Duration.ofDays(1)));

        boolean bloqueado = servicio.estaBloqueado(organizador);

        assertThat(bloqueado).isFalse();
    }

    @Test
    void conLaFechaDeFinPorVenirSigueBloqueado() {
        Usuario organizador = usuario(EstadoUsuario.BLOQUEADO, true);
        vigente(AHORA.plus(Duration.ofDays(1)));

        boolean bloqueado = servicio.estaBloqueado(organizador);

        assertThat(bloqueado).isTrue();
    }

    @Test
    void unBloqueoSinFechaDeFinSigueVigente() {
        Usuario organizador = usuario(EstadoUsuario.BLOQUEADO, true);
        vigente(null);

        boolean bloqueado = servicio.estaBloqueado(organizador);

        assertThat(bloqueado).isTrue();
    }

    @Test
    void unBloqueadoSinFilaDeBloqueoSigueBloqueado() {
        Usuario organizador = usuario(EstadoUsuario.BLOQUEADO, true);
        when(bloqueoRepository.findFirstByUsuarioIdAndAlcanceAndLevantadoEnIsNullOrderByDesdeDesc(ID,
                AlcanceBloqueo.USUARIO)).thenReturn(Optional.empty());

        boolean bloqueado = servicio.estaBloqueado(organizador);

        assertThat(bloqueado).isTrue();
    }

    // --- bloquear ----------------------------------------------------------------

    @Test
    void bloquearQuedaEnLaAuditoriaConQuienMotivoYFechaDeFin() {
        Usuario usuario = usuario(EstadoUsuario.ACTIVO, true);
        Instant hasta = AHORA.plus(Duration.ofDays(7));
        when(bloqueoRepository.save(any(Bloqueo.class))).thenAnswer(inv -> inv.getArgument(0));
        when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of(9L));

        Bloqueo bloqueo = servicio.bloquear(usuario, "  Insultos en el chat  ", hasta);

        assertThat(bloqueo.getMotivo()).isEqualTo("Insultos en el chat");
        assertThat(bloqueo.getHasta()).isEqualTo(hasta);
        assertThat(bloqueo.getAlcance()).isEqualTo(AlcanceBloqueo.USUARIO);
        assertThat(bloqueo.getUsuario()).isSameAs(usuario);
        assertThat(usuario.getEstado()).isEqualTo(EstadoUsuario.BLOQUEADO);
        verify(auditoriaService).registrar(9L, AccionAuditoria.BLOQUEO, EntidadAuditoria.USUARIO, "3",
                Map.of("motivo", "Insultos en el chat", "hasta", hasta.toString()));
    }

    @Test
    void unBloqueoSinFechaDeFinQuedaComoIndefinido() {
        when(bloqueoRepository.save(any(Bloqueo.class))).thenAnswer(inv -> inv.getArgument(0));

        servicio.bloquear(usuario(EstadoUsuario.ACTIVO, true), "Motivo", null);

        verify(auditoriaService).registrar(null, AccionAuditoria.BLOQUEO, EntidadAuditoria.USUARIO, "3",
                Map.of("motivo", "Motivo", "hasta", "indefinido"));
    }

    // --- levantar ----------------------------------------------------------------

    @ParameterizedTest(name = "email verificado = {0}: vuelve a {1}")
    @CsvSource({"true, ACTIVO", "false, PENDIENTE_VERIFICACION"})
    void soporteDesbloqueaYElUsuarioVuelveAlEstadoQueLeTocaPorSuEmail(boolean emailVerificado, EstadoUsuario esperado) {
        Usuario usuario = usuario(EstadoUsuario.BLOQUEADO, emailVerificado);
        when(auditor.getCurrentAuditor()).thenReturn(Optional.of("9"));
        vigente(null);

        servicio.levantar(usuario);

        assertThat(usuario.getEstado()).isEqualTo(esperado);
        verify(bloqueoRepository).levantarAbiertos(ID, AlcanceBloqueo.USUARIO, AHORA, "9");
    }

    @Test
    void desbloquearQuedaEnLaAuditoriaConElMotivoDelBloqueo() {
        Usuario usuario = usuario(EstadoUsuario.BLOQUEADO, true);
        when(auditor.getCurrentAuditor()).thenReturn(Optional.of("9"));
        when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of(9L));
        vigente(null);

        servicio.levantar(usuario);

        verify(auditoriaService).registrar(9L, AccionAuditoria.DESBLOQUEO, EntidadAuditoria.USUARIO, "3",
                Map.of("motivo", "Insultos en el chat", "vencido", false));
    }

    @ParameterizedTest(name = "fin {0}: se levanta = {1}")
    @CsvSource({"vencido, true, ACTIVO", "vigente, false, BLOQUEADO", "indefinido, false, BLOQUEADO"})
    void levantarSiVencioSoloConLaFechaPasada(String fin, boolean levanta, EstadoUsuario estado) {
        Usuario usuario = usuario(EstadoUsuario.BLOQUEADO, true);
        vigente(switch (fin) {
            case "vencido" -> AHORA.minus(Duration.ofDays(1));
            case "vigente" -> AHORA.plus(Duration.ofDays(1));
            default -> null;
        });
        if (levanta) {
            when(auditor.getCurrentAuditor()).thenReturn(Optional.empty());
        }

        boolean levantado = servicio.levantarSiVencio(usuario);

        assertThat(levantado).isEqualTo(levanta);
        assertThat(usuario.getEstado()).isEqualTo(estado);
    }

    @Test
    void elDesbloqueoAlVencerQuedaComoDelSistema() {
        Usuario usuario = usuario(EstadoUsuario.BLOQUEADO, true);
        vigente(AHORA.minus(Duration.ofDays(1)));
        when(auditor.getCurrentAuditor()).thenReturn(Optional.empty());

        servicio.levantarSiVencio(usuario);

        verify(bloqueoRepository).levantarAbiertos(ID, AlcanceBloqueo.USUARIO, AHORA, AuditConstants.SISTEMA);
        verify(auditoriaService).registrar(null, AccionAuditoria.DESBLOQUEO, EntidadAuditoria.USUARIO, "3",
                Map.of("motivo", "Insultos en el chat", "vencido", true));
    }

    // --- ayudas ------------------------------------------------------------------

    /** El bloqueo abierto del usuario, con su fecha de fin (null es indefinido). */
    private void vigente(Instant hasta) {
        Bloqueo bloqueo = new Bloqueo();
        bloqueo.setAlcance(AlcanceBloqueo.USUARIO);
        bloqueo.setMotivo("Insultos en el chat");
        bloqueo.setDesde(AHORA.minus(Duration.ofDays(2)));
        bloqueo.setHasta(hasta);
        when(bloqueoRepository.findFirstByUsuarioIdAndAlcanceAndLevantadoEnIsNullOrderByDesdeDesc(ID,
                AlcanceBloqueo.USUARIO)).thenReturn(Optional.of(bloqueo));
    }

    private static Usuario usuario(EstadoUsuario estado, boolean emailVerificado) {
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", ID);
        usuario.setUsername("juan");
        usuario.setEstado(estado);
        usuario.setEmailVerificado(emailVerificado);
        return usuario;
    }
}
