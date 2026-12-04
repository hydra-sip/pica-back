package com.hydra.pica.plataforma_pica.rifa.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.rifa.domain.Numero;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Ticket;
import com.hydra.pica.plataforma_pica.rifa.dto.VentaRifa;
import com.hydra.pica.plataforma_pica.rifa.repository.NumeroRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import com.hydra.pica.plataforma_pica.rifa.service.VentasRifaService.VentasDeLaRifa;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class VentasRifaServiceTest {

    private static final Long ORGANIZADOR = 5L;

    @Mock private NumeroRepository numeroRepository;
    @Mock private RifaRepository rifaRepository;

    @InjectMocks private VentasRifaService service;

    @Test
    @SuppressWarnings("unchecked")
    void elReporteDelOrganizadorVaPorNumero() {
        Rifa rifa = rifa();
        when(rifaRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(7L, ORGANIZADOR)).thenReturn(Optional.of(rifa));
        // la consulta las trae de la compra más nueva a la más vieja
        when(numeroRepository.findAll(any(Specification.class))).thenReturn(List.of(
                vendido(rifa, 15), vendido(rifa, 3), vendido(rifa, 7)));

        VentasDeLaRifa ventas = service.deLaRifa(ORGANIZADOR, 7L);

        assertThat(ventas.titulo()).isEqualTo("Rifa del club");
        assertThat(ventas.ventas()).extracting(VentaRifa::numero).containsExactly(3, 7, 15);
    }

    @Test
    void laRifaDeOtroOrganizadorNoExiste() {
        when(rifaRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(7L, ORGANIZADOR)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.deLaRifa(ORGANIZADOR, 7L)).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_NO_ENCONTRADA);
        });
        verifyNoInteractions(numeroRepository);
    }

    private static Rifa rifa() {
        Rifa rifa = new Rifa();
        ReflectionTestUtils.setField(rifa, "id", 7L);
        rifa.setTitulo("Rifa del club");
        rifa.setOrganizador(usuario("org"));
        rifa.setPrecioNumero(new BigDecimal("500"));
        return rifa;
    }

    private static Numero vendido(Rifa rifa, int numero) {
        Ticket ticket = new Ticket();
        ticket.setCodigo("R7-" + numero);
        ticket.setComprador(usuario("comprador" + numero));
        ReflectionTestUtils.setField(ticket, "creadoEn", Instant.parse("2026-11-20T15:00:00Z"));
        return Numero.vendido(rifa, numero, ticket);
    }

    private static Usuario usuario(String username) {
        Persona persona = new Persona();
        persona.setNombres(username);
        persona.setApellidos("Test");
        Usuario usuario = new Usuario();
        usuario.setUsername(username);
        usuario.setPersona(persona);
        return usuario;
    }
}
