package com.hydra.pica.plataforma_pica.rifa.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import com.hydra.pica.plataforma_pica.common.config.RifaConfig.RifaProperties;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.control.service.BloqueoService;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoNumero;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Numero;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.domain.SelloRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Ticket;
import com.hydra.pica.plataforma_pica.rifa.dto.LineaListaSellada;
import com.hydra.pica.plataforma_pica.rifa.repository.NumeroRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.PremioRifaRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.SelloTorneo;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/** La rifa como la ve el público (HU-403, HU-504): un borrador no existe y el sorteo se ve recién al sortearse. */
@ExtendWith(MockitoExtension.class)
class RifaPublicaServiceTest {

    private static final Instant AHORA = Instant.parse("2026-12-01T12:00:00Z");

    @Mock private RifaRepository rifaRepository;
    @Mock private PremioRifaRepository premioRifaRepository;
    @Mock private NumeroRepository numeroRepository;
    @Mock private Drand drand;
    @Mock private BloqueoService bloqueoService;

    private RifaPublicaService rifaPublicaService;
    private Rifa rifa;

    @BeforeEach
    void setUp() {
        rifaPublicaService = new RifaPublicaService(rifaRepository, premioRifaRepository, numeroRepository,
                new RifaProperties(Duration.ofMinutes(10), 10), drand, bloqueoService, Clock.fixed(AHORA, ZoneOffset.UTC));
        rifa = new Rifa();
        ReflectionTestUtils.setField(rifa, "id", 10L);
        rifa.setOrganizador(new Usuario());
        rifa.setPrecioNumero(BigDecimal.TEN);
        rifa.setNumeroDesde(1);
        rifa.setNumeroHasta(100);
    }

    @Test
    void unBorradorNoExisteParaElPublico() {
        rifa.setEstado(EstadoRifa.BORRADOR);
        when(rifaRepository.findByIdAndEliminadoEnIsNull(10L)).thenReturn(Optional.of(rifa));

        assertNoEncontrada(() -> rifaPublicaService.detalle(10L));
        assertNoEncontrada(() -> rifaPublicaService.numerosOcupados(10L));
    }

    @Test
    void conElOrganizadorBloqueadoLaFichaAvisaQueLaVentaEstaSuspendida() {
        rifa.setEstado(EstadoRifa.EN_VENTA);
        when(rifaRepository.findByIdAndEliminadoEnIsNull(10L)).thenReturn(Optional.of(rifa));
        when(bloqueoService.estaBloqueado(rifa.getOrganizador())).thenReturn(true);

        assertThat(rifaPublicaService.detalle(10L).ventaSuspendida()).isTrue();
    }

    @Test
    void conElOrganizadorSinBloquearLaVentaSigue() {
        rifa.setEstado(EstadoRifa.EN_VENTA);
        when(rifaRepository.findByIdAndEliminadoEnIsNull(10L)).thenReturn(Optional.of(rifa));
        when(bloqueoService.estaBloqueado(rifa.getOrganizador())).thenReturn(false);

        assertThat(rifaPublicaService.detalle(10L).ventaSuspendida()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = EstadoRifa.class, names = {"CERRADA", "SORTEADA", "EN_REVISION", "LIQUIDADA", "CANCELADA"})
    void unaRifaQueNoEstaEnVentaNoAvisaSuspensionAunqueElOrganizadorEsteBloqueado(EstadoRifa estado) {
        rifa.setEstado(estado);
        when(rifaRepository.findByIdAndEliminadoEnIsNull(10L)).thenReturn(Optional.of(rifa));

        assertThat(rifaPublicaService.detalle(10L).ventaSuspendida()).isFalse();

        verifyNoInteractions(bloqueoService);
    }

    @Test
    @SuppressWarnings("unchecked")
    void antesDelSorteoNoHayDatosDelSorteoNiFiguraEntreLasSorteadas() {
        rifa.setEstado(EstadoRifa.CERRADA);
        when(rifaRepository.findByIdAndEliminadoEnIsNull(10L)).thenReturn(Optional.of(rifa));
        when(rifaRepository.findByEstadoInAndEliminadoEnIsNull(any(), any())).thenReturn(Page.empty());

        assertThatThrownBy(() -> rifaPublicaService.sorteo(10L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_NO_SORTEADA);
                });
        rifaPublicaService.listarSorteadas(PageRequest.of(0, 50));

        ArgumentCaptor<Collection<EstadoRifa>> estados = ArgumentCaptor.forClass(Collection.class);
        ArgumentCaptor<Pageable> pagina = ArgumentCaptor.forClass(Pageable.class);
        verify(rifaRepository).findByEstadoInAndEliminadoEnIsNull(estados.capture(), pagina.capture());
        assertThat(estados.getValue()).containsExactlyInAnyOrder(EstadoRifa.SORTEADA, EstadoRifa.EN_REVISION,
                EstadoRifa.LIQUIDADA);
        assertThat(pagina.getValue().getSort()).isEqualTo(Sort.by(Sort.Direction.DESC, "semillaObtenidaEn", "id"));
    }

    @Test
    void elDesgloseDeLaListaSelladaDaElMismoHash() {
        rifa.setEstado(EstadoRifa.EN_VENTA);
        when(rifaRepository.findByIdAndEliminadoEnIsNull(10L)).thenReturn(Optional.of(rifa));
        assertNoEncontrada(() -> rifaPublicaService.listaSellada(10L));
        List<Numero> vendidos = List.of(vendido(12, "R10-BBB", 8L), vendido(5, "R10-AAA", 9L));
        rifa.setEstado(EstadoRifa.CERRADA);
        rifa.setListaSelladaEn(AHORA);
        rifa.setVersionSorteo(2);
        when(numeroRepository.findByIdRifaIdAndEstado(10L, EstadoNumero.VENDIDO)).thenReturn(vendidos);

        List<LineaListaSellada> lista = rifaPublicaService.listaSellada(10L);

        assertThat(lista).containsExactly(new LineaListaSellada(5, "R10-AAA", "C1"),
                new LineaListaSellada(12, "R10-BBB", "C2"));
        String texto = lista.stream().map(l -> l.numero() + ";" + l.ticketCodigo() + ";" + l.comprador())
                .collect(Collectors.joining("\n"));
        assertThat(SelloTorneo.sha256(texto)).isEqualTo(SelloRifa.lista(vendidos, 2));
    }

    @Test
    void unaListaSelladaAntesDelCambioNoLlevaComprador() {
        rifa.setEstado(EstadoRifa.SORTEADA);
        rifa.setListaSelladaEn(AHORA);
        rifa.setVersionSorteo(1);
        when(rifaRepository.findByIdAndEliminadoEnIsNull(10L)).thenReturn(Optional.of(rifa));
        when(numeroRepository.findByIdRifaIdAndEstado(10L, EstadoNumero.VENDIDO))
                .thenReturn(List.of(vendido(5, "R10-AAA", 9L)));

        assertThat(rifaPublicaService.listaSellada(10L)).containsExactly(new LineaListaSellada(5, "R10-AAA", null));
    }

    private Numero vendido(int numero, String codigo, Long compradorId) {
        Usuario comprador = new Usuario();
        ReflectionTestUtils.setField(comprador, "id", compradorId);
        Ticket ticket = new Ticket();
        ticket.setCodigo(codigo);
        ticket.setComprador(comprador);
        return Numero.vendido(rifa, numero, ticket);
    }

    private static void assertNoEncontrada(ThrowingCallable llamada) {
        assertThatThrownBy(llamada).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_NO_ENCONTRADA);
        });
    }
}
