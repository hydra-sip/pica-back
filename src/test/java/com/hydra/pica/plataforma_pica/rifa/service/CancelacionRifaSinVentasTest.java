package com.hydra.pica.plataforma_pica.rifa.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;

import com.hydra.pica.plataforma_pica.control.domain.AccionAuditoria;
import com.hydra.pica.plataforma_pica.control.domain.Auditoria;
import com.hydra.pica.plataforma_pica.control.repository.AuditoriaRepository;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoNumero;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.event.RifaCancelada;
import com.hydra.pica.plataforma_pica.rifa.repository.NumeroRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

/** Una rifa que vence sin ningún número vendido se cancela sola (PICA-445). */
@ExtendWith(MockitoExtension.class)
class CancelacionRifaSinVentasTest {

    @Mock private RifaRepository rifaRepository;
    @Mock private NumeroRepository numeroRepository;
    @Mock private AuditoriaRepository auditoriaRepository;
    @Mock private ApplicationEventPublisher eventos;

    @InjectMocks private CancelacionRifaSinVentas cancelacion;

    @Test
    void sinVentasEsSinNingunNumeroVendido() {
        Rifa rifa = rifa();
        when(numeroRepository.countByIdRifaIdAndEstado(10L, EstadoNumero.VENDIDO)).thenReturn(0L, 1L);

        assertThat(cancelacion.sinVentas(rifa)).isTrue();
        assertThat(cancelacion.sinVentas(rifa)).isFalse();
    }

    @Test
    void cancelaBorraLasReservasYDejaElMotivoEnLaAuditoria() {
        Rifa rifa = rifa();
        when(numeroRepository.borrarReservas(10L)).thenReturn(2);
        when(rifaRepository.saveAndFlush(rifa)).thenReturn(rifa);

        cancelacion.cancelar(rifa);

        assertThat(rifa.getEstado()).isEqualTo(EstadoRifa.CANCELADA);
        ArgumentCaptor<Auditoria> auditoria = ArgumentCaptor.forClass(Auditoria.class);
        verify(auditoriaRepository).save(auditoria.capture());
        assertThat(auditoria.getValue().getAccion()).isEqualTo(AccionAuditoria.CANCELACION);
        assertThat(auditoria.getValue().getEntidadId()).isEqualTo("10");
        assertThat(auditoria.getValue().getDetalle()).isEqualTo(
                Map.of("motivo", "SIN_VENTAS", "estadoAnterior", "EN_VENTA", "reservasBorradas", 2));
        verify(eventos).publishEvent(new RifaCancelada(10L, 20L));
    }

    private static Rifa rifa() {
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", 20L);
        Rifa rifa = new Rifa();
        ReflectionTestUtils.setField(rifa, "id", 10L);
        rifa.setEstado(EstadoRifa.EN_VENTA);
        rifa.setTorneo(torneo);
        return rifa;
    }
}
