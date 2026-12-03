package com.hydra.pica.plataforma_pica.rifa.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.control.repository.AuditoriaRepository;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.repository.NumeroRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Cuándo no se cierra la venta de una rifa (HU-407, PICA-445). El sellado, con la lista y el compromiso, está en
 * CierreVentaIntegracionTest. La rifa 10 es del organizador 1.
 */
@ExtendWith(MockitoExtension.class)
class CierreVentaServiceTest {

    private static final Instant AHORA = Instant.parse("2026-12-01T12:00:00Z");

    @Mock private RifaRepository rifaRepository;
    @Mock private NumeroRepository numeroRepository;
    @Mock private AuditoriaRepository auditoriaRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private RifaService rifaService;
    @Mock private ApplicationEventPublisher eventos;
    @Mock private Drand drand;
    @Mock private CancelacionRifaSinVentas cancelacion;

    private CierreVentaService cierreVentaService;
    private Rifa rifa;

    @BeforeEach
    void setUp() {
        cierreVentaService = new CierreVentaService(rifaRepository, numeroRepository, auditoriaRepository,
                usuarioRepository, rifaService, eventos, drand, cancelacion, Clock.fixed(AHORA, ZoneOffset.UTC));
        Usuario organizador = new Usuario();
        ReflectionTestUtils.setField(organizador, "id", 1L);
        rifa = new Rifa();
        ReflectionTestUtils.setField(rifa, "id", 10L);
        rifa.setOrganizador(organizador);
        rifa.setEstado(EstadoRifa.EN_VENTA);
        rifa.setVentaHasta(AHORA.plusSeconds(3600));
    }

    @Test
    void sinVentasNoSeCierraAManoYConservaLasReservas() {
        when(rifaRepository.buscarBloqueado(10L)).thenReturn(Optional.of(rifa));
        when(cancelacion.sinVentas(rifa)).thenReturn(true);

        assertConflicto(() -> cierreVentaService.cerrar(1L, 10L), CodigoError.RIFA_SIN_VENTAS);

        assertThat(rifa.getEstado()).isEqualTo(EstadoRifa.EN_VENTA);
        assertThat(rifa.getListaHash()).isNull();
        verify(numeroRepository, never()).borrarReservas(any());
    }

    @Test
    void laRifaDeOtroNoSeCierra() {
        when(rifaRepository.buscarBloqueado(10L)).thenReturn(Optional.of(rifa));

        assertThatThrownBy(() -> cierreVentaService.cerrar(7L, 10L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_NO_ENCONTRADA);
                });
    }

    @Test
    void unBorradorNoSeCierra() {
        rifa.setEstado(EstadoRifa.BORRADOR);
        when(rifaRepository.buscarBloqueado(10L)).thenReturn(Optional.of(rifa));

        assertConflicto(() -> cierreVentaService.cerrar(1L, 10L), CodigoError.RIFA_NO_EDITABLE);
    }

    @Test
    void unaListaYaSelladaNoSeVuelveACerrar() {
        rifa.setListaSelladaEn(AHORA.minusSeconds(60));
        when(rifaRepository.buscarBloqueado(10L)).thenReturn(Optional.of(rifa));

        assertConflicto(() -> cierreVentaService.cerrar(1L, 10L), CodigoError.LISTA_SELLADA);
    }

    @Test
    void laTareaNoCierraUnaRifaConLaVentaAbiertaNiUnaQueYaNoEstaEnVenta() {
        when(rifaRepository.buscarBloqueado(10L)).thenReturn(Optional.of(rifa));
        when(rifaRepository.buscarBloqueado(11L)).thenReturn(Optional.empty());

        assertThat(cierreVentaService.cerrarSiVencio(10L, AHORA)).isFalse();
        rifa.setEstado(EstadoRifa.CERRADA);
        assertThat(cierreVentaService.cerrarSiVencio(10L, AHORA.plusSeconds(7200))).isFalse();
        assertThat(cierreVentaService.cerrarSiVencio(11L, AHORA)).isFalse();
    }

    @Test
    void alVencerSinVentasLaTareaCancelaLaRifaEnVezDeCerrarla() {
        rifa.setVentaHasta(AHORA.minusSeconds(60));
        when(rifaRepository.buscarBloqueado(10L)).thenReturn(Optional.of(rifa));
        when(cancelacion.sinVentas(rifa)).thenReturn(true);

        assertThat(cierreVentaService.cerrarSiVencio(10L, AHORA)).isFalse();

        verify(cancelacion).cancelar(rifa);
    }

    private static void assertConflicto(ThrowingCallable llamada, CodigoError codigo) {
        assertThatThrownBy(llamada).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(e.getCodigo()).isEqualTo(codigo);
        });
    }
}
