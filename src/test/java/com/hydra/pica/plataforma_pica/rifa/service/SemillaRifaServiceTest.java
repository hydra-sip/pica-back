package com.hydra.pica.plataforma_pica.rifa.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/** La semilla del sorteo (HU-502, HU-503): la de drand en la ronda de la fecha del sorteo, después del compromiso. */
@ExtendWith(MockitoExtension.class)
class SemillaRifaServiceTest {

    private static final Instant AHORA = Instant.parse("2026-12-01T12:00:00Z");
    private static final Instant SORTEO = Instant.parse("2026-12-01T11:59:30Z");

    @Mock private RifaRepository rifaRepository;
    @Mock private Drand drand;

    private SemillaRifaService semillaRifaService;
    private Rifa rifa;

    @BeforeEach
    void setUp() {
        semillaRifaService = new SemillaRifaService(rifaRepository, drand, Clock.fixed(AHORA, ZoneOffset.UTC));
        rifa = new Rifa();
        ReflectionTestUtils.setField(rifa, "id", 10L);
        rifa.setSorteadaEn(SORTEO);
        rifa.setCompromisoPublicadoEn(Instant.parse("2026-12-01T11:00:00Z"));
    }

    @Test
    void laSemillaEsLaDeDrandEnLaRondaVigenteEnLaFechaDelSorteo() {
        when(rifaRepository.buscarBloqueado(10L)).thenReturn(Optional.of(rifa));
        when(drand.ronda(SORTEO)).thenReturn(5_000_123L);
        when(drand.pulso(5_000_123L)).thenReturn(new Drand.Pulso(5_000_123L, "aleatorio", "firma"));

        Rifa conSemilla = semillaRifaService.obtener(10L);

        assertThat(conSemilla.getSemilla()).isEqualTo("aleatorio");
        assertThat(conSemilla.getSemillaFirma()).isEqualTo("firma");
        assertThat(conSemilla.getSemillaRonda()).isEqualTo(5_000_123L);
        assertThat(conSemilla.getSemillaObtenidaEn()).isEqualTo(AHORA);
    }

    @Test
    void sinElCompromisoPublicadoNoSeObtieneLaSemilla() {
        rifa.setCompromisoPublicadoEn(null);
        when(rifaRepository.buscarBloqueado(10L)).thenReturn(Optional.of(rifa));

        assertThatThrownBy(() -> semillaRifaService.obtener(10L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.COMPROMISO_NO_PUBLICADO);
                });
        verifyNoInteractions(drand);
    }

    @Test
    void obtenidaUnaVezLaSemillaNoCambia() {
        rifa.setSemilla("la de antes");
        when(rifaRepository.buscarBloqueado(10L)).thenReturn(Optional.of(rifa));

        assertThat(semillaRifaService.obtener(10L).getSemilla()).isEqualTo("la de antes");

        verifyNoInteractions(drand);
    }

    @Test
    void unaRifaQueNoExisteNoTieneSemilla() {
        when(rifaRepository.buscarBloqueado(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> semillaRifaService.obtener(10L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_NO_ENCONTRADA);
                });
    }
}
