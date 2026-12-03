package com.hydra.pica.plataforma_pica.rifa.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.hydra.pica.plataforma_pica.billetera.repository.MovimientoRepository;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.security.CurrentUserProvider;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Numero;
import com.hydra.pica.plataforma_pica.rifa.domain.PremioRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Ticket;
import com.hydra.pica.plataforma_pica.rifa.dto.PremioRifaDetalle;
import com.hydra.pica.plataforma_pica.rifa.dto.TicketDetalle;
import com.hydra.pica.plataforma_pica.rifa.repository.NumeroRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.PremioRifaRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.TicketRepository;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Quién ve un ticket (HU-404): su comprador y quien tiene RIFA_ADMINISTRAR; para el resto no existe. El ticket 30 es
 * del usuario 7, en la rifa 10.
 */
@ExtendWith(MockitoExtension.class)
class TicketServiceTest {

    private static final Instant AHORA = Instant.parse("2026-12-01T12:00:00Z");
    private static final Long COMPRADOR = 7L;

    @Mock private TicketRepository ticketRepository;
    @Mock private NumeroRepository numeroRepository;
    @Mock private PremioRifaRepository premioRifaRepository;
    @Mock private MovimientoRepository movimientoRepository;
    @Mock private CurrentUserProvider currentUserProvider;

    private TicketService ticketService;
    private Rifa rifa;

    @BeforeEach
    void setUp() {
        ticketService = new TicketService(ticketRepository, numeroRepository, premioRifaRepository,
                movimientoRepository, currentUserProvider, Clock.fixed(AHORA, ZoneOffset.UTC));
        rifa = new Rifa();
        ReflectionTestUtils.setField(rifa, "id", 10L);
        rifa.setTitulo("Rifa del club");
        rifa.setEstado(EstadoRifa.EN_VENTA);
    }

    @Test
    void unaVentaNoConfirmadaNoTieneTicket() {
        when(ticketRepository.findByCompradorIdOrderByIdDesc(COMPRADOR)).thenReturn(List.of());
        when(ticketRepository.findById(999_999L)).thenReturn(Optional.empty());

        assertThat(ticketService.misTickets(COMPRADOR)).isEmpty();
        assertThatNoEncontrado(999_999L, COMPRADOR);
    }

    @Test
    void elTicketDeOtroNoExiste() {
        when(ticketRepository.findById(30L)).thenReturn(Optional.of(ticket()));
        when(currentUserProvider.getPermisos()).thenReturn(Set.of());

        assertThatNoEncontrado(30L, 8L);
    }

    @Test
    void unAdministradorVeElTicketDeCualquiera() {
        when(ticketRepository.findById(30L)).thenReturn(Optional.of(ticket()));
        when(currentUserProvider.getPermisos()).thenReturn(Set.of("RIFA_ADMINISTRAR"));

        TicketDetalle detalle = ticketService.detalle(8L, 30L);

        assertThat(detalle.compradorId()).isEqualTo(COMPRADOR);
        assertThat(detalle.esComprador()).isFalse();
    }

    @Test
    void elCompradorVeSusNumerosYLoQueLeAcreditoLaLiquidacionPorSuPremio() {
        rifa.setEstado(EstadoRifa.LIQUIDADA);
        Ticket ticket = ticket();
        when(ticketRepository.findById(30L)).thenReturn(Optional.of(ticket));
        when(numeroRepository.findByTicketIdOrderByIdNumero(30L))
                .thenReturn(List.of(Numero.vendido(rifa, 5, ticket), Numero.vendido(rifa, 7, ticket)));
        when(premioRifaRepository.buscarPorRifa(10L)).thenReturn(List.of(premio(1, 5), premio(2, 90)));
        when(movimientoRepository.sumaDeReferencias(List.of("liq-r10-premio-1"))).thenReturn(new BigDecimal("900.00"));

        TicketDetalle detalle = ticketService.detalle(COMPRADOR, 30L);

        assertThat(detalle.esComprador()).isTrue();
        assertThat(detalle.numeros()).containsExactly(5, 7);
        assertThat(detalle.premiosGanados()).extracting(PremioRifaDetalle::puesto).containsExactly(1);
        assertThat(detalle.premioAcreditado()).isEqualByComparingTo("900.00");
    }

    @Test
    void antesDeLiquidarNoHayPremioAcreditado() {
        Ticket ticket = ticket();
        when(ticketRepository.findById(30L)).thenReturn(Optional.of(ticket));
        when(numeroRepository.findByTicketIdOrderByIdNumero(30L)).thenReturn(List.of(Numero.vendido(rifa, 5, ticket)));
        rifa.setEstado(EstadoRifa.SORTEADA);
        when(premioRifaRepository.buscarPorRifa(10L)).thenReturn(List.of(premio(1, 5)));

        assertThat(ticketService.detalle(COMPRADOR, 30L).premioAcreditado()).isNull();
    }

    private Ticket ticket() {
        Persona persona = new Persona();
        persona.setNombres("Ana");
        persona.setApellidos("Test");
        Usuario comprador = new Usuario();
        ReflectionTestUtils.setField(comprador, "id", COMPRADOR);
        comprador.setPersona(persona);
        Ticket ticket = new Ticket();
        ReflectionTestUtils.setField(ticket, "id", 30L);
        ticket.setRifa(rifa);
        ticket.setComprador(comprador);
        ticket.setMonto(new BigDecimal("1000.00"));
        ticket.setComision(new BigDecimal("100.00"));
        return ticket;
    }

    private PremioRifa premio(int puesto, Integer numeroGanador) {
        PremioRifa premio = new PremioRifa(rifa, puesto);
        premio.setPct(50);
        premio.setNumeroGanador(numeroGanador);
        return premio;
    }

    private void assertThatNoEncontrado(Long ticketId, Long usuarioId) {
        assertThatThrownBy(() -> ticketService.detalle(usuarioId, ticketId))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.TICKET_NO_ENCONTRADO);
                });
    }
}
