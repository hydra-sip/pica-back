package com.hydra.pica.plataforma_pica.torneo.service;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import com.hydra.pica.plataforma_pica.billetera.domain.Billetera;
import com.hydra.pica.plataforma_pica.billetera.domain.Movimiento;
import com.hydra.pica.plataforma_pica.billetera.repository.CustodiaRepository;
import com.hydra.pica.plataforma_pica.billetera.repository.MovimientoRepository;
import com.hydra.pica.plataforma_pica.common.email.EmailService;
import com.hydra.pica.plataforma_pica.torneo.domain.Cancelacion;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoCancelacion;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.event.CancelacionResuelta;
import com.hydra.pica.plataforma_pica.torneo.repository.CancelacionRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.GastoCancelacionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Los mails de una cancelación resuelta (HU-605). El desglose de una aprobada lo cubre la integración. */
@ExtendWith(MockitoExtension.class)
class AvisoCancelacionTest {

    private static final Long TORNEO_ID = 17L;

    @Mock private CancelacionRepository cancelacionRepository;
    @Mock private GastoCancelacionRepository gastoCancelacionRepository;
    @Mock private CustodiaRepository custodiaRepository;
    @Mock private MovimientoRepository movimientoRepository;
    @Mock private EmailService emailService;

    @InjectMocks private AvisoCancelacion avisoCancelacion;

    private final Torneo torneo = DatosDePrueba.torneo(TORNEO_ID, DatosDePrueba.usuario(1L, "org_rev"),
            EstadoTorneo.CANCELADO);

    @Test
    void alRechazarCadaUnoRecibeElCienPorCientoConElMotivo() {
        resuelta(EstadoCancelacion.RECHAZADA, "Los comprobantes no son del torneo", reintegro(11L, "jug_rev_1"));

        avisoCancelacion.avisar(new CancelacionResuelta(TORNEO_ID));

        verify(emailService).enviarAviso("jug_rev_1@example.com", "Se canceló Torneo a revisar", """
                Se canceló Torneo a revisar. Motivo: Se inundó la cancha

                Soporte rechazó los gastos que declaró el organizador: Los comprobantes no son del torneo.

                Te devolvimos $1100 (100 %) a tu billetera.
                """);
        verify(emailService).enviarAviso("org_rev@example.com", "Soporte revisó la cancelación de Torneo a revisar",
                "Soporte rechazó los gastos de la cancelación de Torneo a revisar: Los comprobantes no son del torneo. "
                        + "Se devolvió todo a los participantes.\n");
    }

    @Test
    void enLaCancelacionAutomaticaSoloLesLlegaAQuienesPagaron() {
        resuelta(EstadoCancelacion.AUTOMATICA, null, reintegro(11L, "jug_auto"));

        avisoCancelacion.avisar(new CancelacionResuelta(TORNEO_ID));

        verify(emailService).enviarAviso("jug_auto@example.com", "Se canceló Torneo a revisar", """
                Se canceló Torneo a revisar. Motivo: Se inundó la cancha

                Te devolvimos $1100 (100 % de lo que pagaste) a tu billetera.
                """);
        verify(emailService, times(1)).enviarAviso(anyString(), anyString(), anyString());
    }

    @Test
    void siUnMailFallaLosDemasSalenIgual() {
        resuelta(EstadoCancelacion.RECHAZADA, "No", reintegro(11L, "jug_rev_0"), reintegro(12L, "jug_rev_1"),
                reintegro(13L, "jug_rev_2"));
        doThrow(new IllegalStateException("SMTP caído")).when(emailService)
                .enviarAviso(eq("jug_rev_0@example.com"), anyString(), anyString());

        avisoCancelacion.avisar(new CancelacionResuelta(TORNEO_ID));

        verify(emailService, times(4)).enviarAviso(anyString(), anyString(), anyString());
    }

    /** La cancelación resuelta del torneo y los reintegros que salieron. */
    private void resuelta(EstadoCancelacion estado, String motivoRechazo, Movimiento... reintegros) {
        torneo.setNombre("Torneo a revisar");
        torneo.setMotivoCancelacion("Se inundó la cancha");
        Cancelacion cancelacion = new Cancelacion();
        cancelacion.setTorneo(torneo);
        cancelacion.setEstado(estado);
        cancelacion.setMotivoRechazo(motivoRechazo);
        when(cancelacionRepository.findByTorneoId(TORNEO_ID)).thenReturn(Optional.of(cancelacion));
        when(custodiaRepository.findByTorneoId(TORNEO_ID)).thenReturn(Optional.empty());
        when(movimientoRepository.reintegrosDelTorneo(TORNEO_ID)).thenReturn(List.of(reintegros));
    }

    private static Movimiento reintegro(Long billeteraId, String username) {
        Billetera billetera = Billetera.nuevaPara(DatosDePrueba.usuario(billeteraId + 100, username));
        DatosDePrueba.id(billetera, billeteraId);
        Movimiento reintegro = new Movimiento();
        reintegro.setBilletera(billetera);
        reintegro.setMonto(new BigDecimal("1100.00"));
        return reintegro;
    }
}
