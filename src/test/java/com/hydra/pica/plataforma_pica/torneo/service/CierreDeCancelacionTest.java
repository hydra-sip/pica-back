package com.hydra.pica.plataforma_pica.torneo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import com.hydra.pica.plataforma_pica.billetera.service.Reintegrador;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.event.TorneoEstadoCambiado;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

/** Lo que pasa cuando se resuelve una cancelación (HU-605), automática o revisada por soporte. */
@ExtendWith(MockitoExtension.class)
class CierreDeCancelacionTest {

    private static final Long TORNEO_ID = 17L;
    private static final Set<EstadoInscripcion> EN_CURSO_O_CONFIRMADAS =
            Set.of(EstadoInscripcion.BORRADOR, EstadoInscripcion.PENDIENTE_PAGO, EstadoInscripcion.CONFIRMADA);

    @Mock private InscripcionRepository inscripcionRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private Reintegrador reintegrador;
    @Mock private ApplicationEventPublisher eventos;
    @Mock private RifaRepository rifaRepository;

    @InjectMocks private CierreDeCancelacion cierreDeCancelacion;

    private final Torneo torneo = DatosDePrueba.torneo(TORNEO_ID, null, EstadoTorneo.INSCRIPCION_ABIERTA);

    @Test
    void lasConfirmadasQuedanReintegradasYLasQueNoTerminaronDePagarCanceladas() {
        Inscripcion confirmada = inscripcion(EstadoInscripcion.CONFIRMADA);
        Inscripcion pendiente = inscripcion(EstadoInscripcion.PENDIENTE_PAGO);
        Inscripcion borrador = inscripcion(EstadoInscripcion.BORRADOR);
        when(inscripcionRepository.findByTorneoIdAndEstadoInOrderByIdAsc(TORNEO_ID, EN_CURSO_O_CONFIRMADAS))
                .thenReturn(List.of(confirmada, pendiente, borrador));

        cierreDeCancelacion.cerrar(torneo);

        assertThat(confirmada.getEstado()).isEqualTo(EstadoInscripcion.REINTEGRADA);
        assertThat(pendiente.getEstado()).isEqualTo(EstadoInscripcion.CANCELADA);
        assertThat(borrador.getEstado()).isEqualTo(EstadoInscripcion.CANCELADA);
    }

    @Test
    void elTorneoQuedaCanceladoYDevuelveLoQueReintegroConLaRetencionDeSoporte() {
        Reintegrador.Retencion retencion = new Reintegrador.Retencion(1L, new BigDecimal("450.50"));
        when(reintegrador.reintegrarTorneo(TORNEO_ID, "Torneo 17", retencion)).thenReturn(new BigDecimal("2849.50"));

        BigDecimal reintegrado = cierreDeCancelacion.cerrar(torneo, retencion);

        assertThat(reintegrado).isEqualByComparingTo("2849.50");
        assertThat(torneo.getEstado()).isEqualTo(EstadoTorneo.CANCELADO);
        verify(torneoRepository).saveAndFlush(torneo);
        verify(eventos).publishEvent(
                new TorneoEstadoCambiado(TORNEO_ID, EstadoTorneo.INSCRIPCION_ABIERTA, EstadoTorneo.CANCELADO));
    }

    // PICA-545: el aporte de una rifa ya liquidada vuelve a los compradores; las que no se liquidaron lo hacen ellas
    @Test
    void elAporteDeUnaRifaYaLiquidadaVuelveALosCompradoresYElDeUnaSinLiquidarNo() {
        Rifa liquidada = rifa(30L, EstadoRifa.LIQUIDADA);
        Rifa sorteada = rifa(31L, EstadoRifa.SORTEADA);
        when(rifaRepository.findByTorneoIdAndEliminadoEnIsNull(TORNEO_ID)).thenReturn(List.of(liquidada, sorteada));
        when(rifaRepository.buscarBloqueado(30L)).thenReturn(Optional.of(liquidada));
        when(rifaRepository.buscarBloqueado(31L)).thenReturn(Optional.of(sorteada));

        cierreDeCancelacion.cerrar(torneo);

        verify(reintegrador).reintegrarAporteDeLaRifa(30L);
        verify(reintegrador, never()).reintegrarAporteDeLaRifa(31L);
    }

    private static Rifa rifa(Long id, EstadoRifa estado) {
        Rifa rifa = new Rifa();
        ReflectionTestUtils.setField(rifa, "id", id);
        rifa.setEstado(estado);
        return rifa;
    }

    private Inscripcion inscripcion(EstadoInscripcion estado) {
        Inscripcion inscripcion = new Inscripcion();
        inscripcion.setTorneo(torneo);
        inscripcion.setEstado(estado);
        return inscripcion;
    }
}
