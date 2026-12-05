package com.hydra.pica.plataforma_pica.notificacion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.common.email.EmailService;
import com.hydra.pica.plataforma_pica.notificacion.domain.Notificacion;
import com.hydra.pica.plataforma_pica.notificacion.domain.TipoNotificacion;
import com.hydra.pica.plataforma_pica.notificacion.dto.NotificacionDetalle;
import com.hydra.pica.plataforma_pica.notificacion.repository.NotificacionRepository;
import com.hydra.pica.plataforma_pica.realtime.service.RealtimeNotifier;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Entregar una notificación (HU-808): se guarda, sale por WebSocket y por correo. Acá se entrega en el mismo hilo y la
 * transacción es de mentira.
 */
@ExtendWith(MockitoExtension.class)
class NotificacionServiceTest {

    @Mock private NotificacionRepository notificacionRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private RealtimeNotifier realtimeNotifier;
    @Mock private EmailService emailService;
    @Mock private PlatformTransactionManager transacciones;

    private NotificacionService notificacionService;

    @BeforeEach
    void enElMismoHilo() {
        notificacionService = new NotificacionService(notificacionRepository, usuarioRepository, realtimeNotifier,
                emailService, Runnable::run, Runnable::run, transacciones, "http://localhost:5173",
                Clock.fixed(Instant.parse("2031-03-10T18:00:00Z"), ZoneOffset.UTC));
        Usuario ana = new Usuario();
        ana.setEmail("ana@example.com");
        lenient().when(usuarioRepository.findById(7L)).thenReturn(Optional.of(ana));
        lenient().when(notificacionRepository.save(any(Notificacion.class))).thenAnswer(invocacion -> {
            Notificacion guardada = invocacion.getArgument(0);
            ReflectionTestUtils.setField(guardada, "id", 50L);
            return guardada;
        });
    }

    @Test
    void elCorreoLlevaElEnlaceALaWeb() {
        notificacionService.notificar(7L, TipoNotificacion.CHECKIN_ABIERTO, "Check-in abierto",
                "Confirmá antes de las 18:30", "/torneos/copa", Map.of("partidoId", 7));

        verify(emailService).enviarAviso("ana@example.com", "Check-in abierto",
                "Confirmá antes de las 18:30\n\nVer en PICA: http://localhost:5173/torneos/copa");
    }

    @Test
    void siElCorreoFallaQuedaIgual() {
        doThrow(new IllegalStateException("SMTP caído")).when(emailService)
                .enviarAviso(anyString(), anyString(), anyString());

        notificacionService.notificar(7L, TipoNotificacion.CRUCE_INICIADO, "Empezó tu cruce", "A jugar", null, null);

        ArgumentCaptor<Notificacion> guardada = ArgumentCaptor.forClass(Notificacion.class);
        verify(notificacionRepository).save(guardada.capture());
        assertThat(guardada.getValue()).extracting(Notificacion::getUsuarioId, Notificacion::getTipo,
                Notificacion::getTitulo).containsExactly(7L, TipoNotificacion.CRUCE_INICIADO, "Empezó tu cruce");
        ArgumentCaptor<Object> enVivo = ArgumentCaptor.forClass(Object.class);
        verify(realtimeNotifier).publicarUsuario(eq(7L), enVivo.capture());
        assertThat(enVivo.getValue()).isInstanceOfSatisfying(NotificacionDetalle.class, detalle -> {
            assertThat(detalle.id()).isEqualTo(50L);
            assertThat(detalle.datos()).isEmpty();
        });
    }

    // PICA-542: el correo va en su propio executor; mientras espera, la notificación web ya salió
    @Test
    void laWebNoEsperaAlCorreo() {
        List<Runnable> encolados = new ArrayList<>();
        NotificacionService conCorreoAparte = new NotificacionService(notificacionRepository, usuarioRepository,
                realtimeNotifier, emailService, Runnable::run, encolados::add, transacciones, "http://localhost:5173",
                Clock.fixed(Instant.parse("2031-03-10T18:00:00Z"), ZoneOffset.UTC));

        conCorreoAparte.notificar(7L, TipoNotificacion.CRUCE_INICIADO, "Empezó tu cruce", "A jugar", null, null);

        verify(realtimeNotifier).publicarUsuario(eq(7L), any());
        verifyNoInteractions(emailService);
        assertThat(encolados).hasSize(1);
        encolados.get(0).run();
        verify(emailService).enviarAviso("ana@example.com", "Empezó tu cruce", "A jugar");
    }

    @Test
    void unTituloDeMasDe200CaracteresSeRecortaYNoSePierdeElAviso() {
        notificacionService.notificar(7L, TipoNotificacion.CRUCE_INICIADO, "x".repeat(250), "A jugar", null, null);

        ArgumentCaptor<Notificacion> guardada = ArgumentCaptor.forClass(Notificacion.class);
        verify(notificacionRepository).save(guardada.capture());
        assertThat(guardada.getValue().getTitulo()).hasSize(200).endsWith("…");
    }

    @Test
    void siNoSePuedeGuardarNoRompeElHiloDelExecutor() {
        when(notificacionRepository.save(any(Notificacion.class))).thenThrow(new IllegalStateException("base caída"));

        assertThatCode(() -> notificacionService.notificar(7L, TipoNotificacion.CRUCE_INICIADO, "Empezó tu cruce",
                "A jugar", null, null)).doesNotThrowAnyException();
        verifyNoInteractions(realtimeNotifier, emailService);
    }
}
