package com.hydra.pica.plataforma_pica.torneo.service;

import static com.hydra.pica.plataforma_pica.torneo.service.DatosDePrueba.error;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.control.domain.AccionAuditoria;
import com.hydra.pica.plataforma_pica.control.domain.Auditoria;
import com.hydra.pica.plataforma_pica.control.repository.AuditoriaRepository;
import com.hydra.pica.plataforma_pica.control.service.ParametrosPlataforma;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.dto.TorneoInformacion;
import com.hydra.pica.plataforma_pica.torneo.event.WebhookDiscordGuardado;
import com.hydra.pica.plataforma_pica.torneo.repository.PremioRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

/**
 * El webhook de Discord del torneo (PICA-370): quién lo configura, en qué estados, qué queda en la auditoría y cuándo
 * se avisa para mandar el mensaje de prueba. El envío lo cubre el listener de partido.
 */
@ExtendWith(MockitoExtension.class)
class DiscordTorneoServiceTest {

    private static final Long ORGANIZADOR_ID = 1L;
    private static final Long TORNEO_ID = 17L;
    private static final String WEBHOOK = "https://discord.com/api/webhooks/123456789/token-secreto-abcd";
    private static final String OTRO_WEBHOOK = "https://discord.com/api/webhooks/987654321/otro-token-wxyz";

    @Mock private TorneoRepository torneoRepository;
    @Mock private PremioRepository premioRepository;
    @Mock private EdicionTorneo edicionTorneo;
    @Mock private ParametrosPlataforma parametrosPlataforma;
    @Mock private AuditoriaRepository auditoriaRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private ApplicationEventPublisher eventos;

    private DiscordTorneoService service;

    @BeforeEach
    void setUp() {
        TorneosPropios torneosPropios =
                new TorneosPropios(torneoRepository, premioRepository, edicionTorneo, parametrosPlataforma);
        service = new DiscordTorneoService(torneosPropios, auditoriaRepository, usuarioRepository, eventos);
    }

    // --- guardar ------------------------------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = {"BORRADOR", "INSCRIPCION_ABIERTA", "INSCRIPCION_CERRADA", "EN_CURSO"})
    void seConfiguraDesdeElBorradorHastaQueTermina(EstadoTorneo estado) {
        Torneo torneo = conTorneo(estado);

        TorneoInformacion informacion = service.guardar(ORGANIZADOR_ID, TORNEO_ID, WEBHOOK);

        assertThat(torneo.getDiscordWebhook()).isEqualTo(WEBHOOK);
        assertThat(informacion.discordWebhook()).isEqualTo("https://discord.com/api/webhooks/…/••••abcd");
        verify(eventos).publishEvent(new WebhookDiscordGuardado(TORNEO_ID));
    }

    @Test
    void cadaGuardadoQuedaAuditadoSinLaUrl() {
        conTorneo(EstadoTorneo.INSCRIPCION_ABIERTA);

        service.guardar(ORGANIZADOR_ID, TORNEO_ID, WEBHOOK);

        Auditoria auditoria = auditada();
        assertThat(auditoria.getAccion()).isEqualTo(AccionAuditoria.MODIFICACION);
        assertThat(auditoria.getEntidadId()).isEqualTo(String.valueOf(TORNEO_ID));
        assertThat(auditoria.getDetalle()).isEqualTo(Map.of("cambio", "DISCORD", "webhook", "GUARDADO"));
    }

    @Test
    void guardarElMismoWebhookOtraVezVuelveAMandarLaPrueba() {
        conTorneo(EstadoTorneo.INSCRIPCION_ABIERTA);

        service.guardar(ORGANIZADOR_ID, TORNEO_ID, WEBHOOK);
        service.guardar(ORGANIZADOR_ID, TORNEO_ID, WEBHOOK);

        verify(eventos, times(2)).publishEvent(new WebhookDiscordGuardado(TORNEO_ID));
        verify(auditoriaRepository, times(2)).save(any(Auditoria.class));
    }

    @Test
    void otroWebhookReemplazaAlAnteriorYTambienMandaLaPrueba() {
        Torneo torneo = conTorneo(EstadoTorneo.EN_CURSO);
        torneo.setDiscordWebhook(WEBHOOK);

        service.guardar(ORGANIZADOR_ID, TORNEO_ID, OTRO_WEBHOOK);

        assertThat(torneo.getDiscordWebhook()).isEqualTo(OTRO_WEBHOOK);
        verify(eventos).publishEvent(new WebhookDiscordGuardado(TORNEO_ID));
    }

    // --- quitar -------------------------------------------------------------------------------------

    @Test
    void quitarLoBorraYQuedaAuditadoSinMandarNada() {
        Torneo torneo = conTorneo(EstadoTorneo.INSCRIPCION_CERRADA);
        torneo.setDiscordWebhook(WEBHOOK);

        TorneoInformacion informacion = service.quitar(ORGANIZADOR_ID, TORNEO_ID);

        assertThat(torneo.getDiscordWebhook()).isNull();
        assertThat(informacion.discordWebhook()).isNull();
        assertThat(auditada().getDetalle()).isEqualTo(Map.of("cambio", "DISCORD", "webhook", "QUITADO"));
        verifyNoInteractions(eventos);
    }

    @Test
    void sinWebhookQuitarNoAuditaYElTorneoNoLoTrae() {
        conTorneo(EstadoTorneo.INSCRIPCION_ABIERTA);

        TorneoInformacion informacion = service.quitar(ORGANIZADOR_ID, TORNEO_ID);

        assertThat(informacion.discordWebhook()).isNull();
        verify(auditoriaRepository, never()).save(any());
        verifyNoInteractions(eventos);
    }

    // --- quién y cuándo -----------------------------------------------------------------------------

    @Test
    void elTorneoDeOtroOrganizadorNoSeEncuentra() {
        Torneo ajeno = DatosDePrueba.torneo(TORNEO_ID, DatosDePrueba.usuario(99L, "otro_org"),
                EstadoTorneo.INSCRIPCION_ABIERTA);
        when(torneoRepository.buscarBloqueado(TORNEO_ID)).thenReturn(Optional.of(ajeno));

        assertThatThrownBy(() -> service.guardar(ORGANIZADOR_ID, TORNEO_ID, WEBHOOK))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.NOT_FOUND, CodigoError.TORNEO_NO_ENCONTRADO));
        assertThat(ajeno.getDiscordWebhook()).isNull();
        verifyNoInteractions(auditoriaRepository, eventos);
    }

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = {"FINALIZADO", "CANCELACION_EN_REVISION", "CANCELADO"})
    void terminadoNoSeGuarda(EstadoTorneo estado) {
        Torneo torneo = conTorneo(estado);

        assertThatThrownBy(() -> service.guardar(ORGANIZADOR_ID, TORNEO_ID, WEBHOOK))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.CONFLICT, CodigoError.TORNEO_NO_EDITABLE));
        assertThat(torneo.getDiscordWebhook()).isNull();
        verifyNoInteractions(auditoriaRepository, eventos);
    }

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = {"FINALIZADO", "CANCELACION_EN_REVISION", "CANCELADO"})
    void terminadoNoSeQuita(EstadoTorneo estado) {
        Torneo torneo = conTorneo(estado);
        torneo.setDiscordWebhook(WEBHOOK);

        assertThatThrownBy(() -> service.quitar(ORGANIZADOR_ID, TORNEO_ID))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.CONFLICT, CodigoError.TORNEO_NO_EDITABLE));
        assertThat(torneo.getDiscordWebhook()).isEqualTo(WEBHOOK);
        verifyNoInteractions(auditoriaRepository);
    }

    // --- ayudas -------------------------------------------------------------------------------------

    private Torneo conTorneo(EstadoTorneo estado) {
        Torneo torneo = DatosDePrueba.torneo(TORNEO_ID, DatosDePrueba.usuario(ORGANIZADOR_ID, "org_discord"), estado);
        when(torneoRepository.buscarBloqueado(TORNEO_ID)).thenReturn(Optional.of(torneo));
        return torneo;
    }

    private Auditoria auditada() {
        ArgumentCaptor<Auditoria> auditoria = ArgumentCaptor.forClass(Auditoria.class);
        verify(auditoriaRepository).save(auditoria.capture());
        return auditoria.getValue();
    }
}
