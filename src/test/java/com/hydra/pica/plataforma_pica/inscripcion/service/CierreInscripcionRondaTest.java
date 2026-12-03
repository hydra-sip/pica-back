package com.hydra.pica.plataforma_pica.inscripcion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import com.hydra.pica.plataforma_pica.control.repository.AuditoriaRepository;
import com.hydra.pica.plataforma_pica.equipo.repository.NominaRepository;
import com.hydra.pica.plataforma_pica.inscripcion.domain.MotivoCierre;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.partido.domain.SorteoGrupos;
import com.hydra.pica.plataforma_pica.rifa.service.Drand;
import com.hydra.pica.plataforma_pica.torneo.domain.Formato;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * La ronda de drand del sorteo de grupos que se fija al cerrar la inscripción (PICA-489), con el reloj fijo: es la de
 * la fecha de cierre anunciada más el margen, cierre quien cierre y cuando cierre, salvo que esa ronda ya haya salido.
 */
class CierreInscripcionRondaTest {

    /** La red quicknet: una ronda cada 3 segundos desde el genesis. */
    private static final long GENESIS = 1692803367;
    private static final Instant CIERRE_ANUNCIADO = Instant.parse("2026-12-04T15:00:00Z");
    private static final long RONDA_ANUNCIADA = ronda(CIERRE_ANUNCIADO.plus(SorteoGrupos.MARGEN_DEL_CIERRE));

    private final Drand drand = mock(Drand.class);

    CierreInscripcionRondaTest() {
        when(drand.ronda(any())).thenAnswer(i -> ronda(i.getArgument(0)));
    }

    @Test
    void laRondaEsLaDeLaFechaDeCierreAnunciadaMasDosMinutos() {
        assertThat(RONDA_ANUNCIADA).isEqualTo(ronda(Instant.parse("2026-12-04T15:02:00Z")));

        Torneo torneo = cerrar(MotivoCierre.MANUAL, CIERRE_ANUNCIADO.minus(Duration.ofDays(1)));

        assertThat(torneo.getSemillaRonda()).isEqualTo(RONDA_ANUNCIADA);
        assertThat(torneo.getCompromisoHash()).isEqualTo(SorteoGrupos.compromiso(torneo.getListaHash(), RONDA_ANUNCIADA));
    }

    @ParameterizedTest
    @EnumSource(MotivoCierre.class)
    void cerrarAntesNoCambiaLaRondaCierreQuienCierre(MotivoCierre motivo) {
        for (Duration antes : new Duration[] {Duration.ofDays(3), Duration.ofHours(2), Duration.ofMinutes(1),
                Duration.ofSeconds(3), Duration.ZERO}) {
            Torneo torneo = cerrar(motivo, CIERRE_ANUNCIADO.minus(antes));

            assertThat(torneo.getSemillaRonda()).as("cerrado %s antes", antes).isEqualTo(RONDA_ANUNCIADA);
        }
    }

    @Test
    void elCierrePorFechaQueLlegaDentroDelMargenUsaLaRondaAnunciada() {
        // la tarea revisa cada minuto: llega un poco después de la fecha, antes de que salga la ronda
        Torneo torneo = cerrar(MotivoCierre.FECHA, CIERRE_ANUNCIADO.plusSeconds(70));

        assertThat(torneo.getSemillaRonda()).isEqualTo(RONDA_ANUNCIADA);
    }

    @Test
    void siLaRondaAnunciadaEsLaSiguienteAlCierreSeUsaEsa() {
        Instant justoAntes = salida(RONDA_ANUNCIADA).minusSeconds(1);

        Torneo torneo = cerrar(MotivoCierre.FECHA, justoAntes);

        assertThat(torneo.getSemillaRonda()).isEqualTo(RONDA_ANUNCIADA).isEqualTo(ronda(justoAntes) + 1);
    }

    @Test
    void siLaRondaAnunciadaYaSalioEsLaSiguienteAlCierre() {
        // justo cuando sale la ronda anunciada ya no sirve: su valor ya se conoce
        Instant cuandoSale = salida(RONDA_ANUNCIADA);
        Instant muyTarde = CIERRE_ANUNCIADO.plus(Duration.ofHours(5));

        assertThat(cerrar(MotivoCierre.FECHA, cuandoSale).getSemillaRonda()).isEqualTo(RONDA_ANUNCIADA + 1);
        assertThat(cerrar(MotivoCierre.FECHA, muyTarde).getSemillaRonda()).isEqualTo(ronda(muyTarde) + 1);
    }

    @Test
    void conElSorteoAnticipadoEsLaSiguienteAlCierreAunqueFalteParaLaFecha() {
        Instant ahora = CIERRE_ANUNCIADO.minus(Duration.ofDays(2));

        Torneo torneo = cerrar(MotivoCierre.MANUAL, ahora, true);

        assertThat(torneo.getSemillaRonda()).isEqualTo(ronda(ahora) + 1);
        assertThat(torneo.getCompromisoHash()).isEqualTo(SorteoGrupos.compromiso(torneo.getListaHash(), ronda(ahora) + 1));
    }

    @Test
    void sinGruposNoSeFijaRonda() {
        Torneo torneo = torneo(Formato.ELIMINACION_DIRECTA);

        cierre(CIERRE_ANUNCIADO.minus(Duration.ofDays(1)), false).cerrar(torneo, MotivoCierre.MANUAL, 1L);

        assertThat(torneo.getSemillaRonda()).isNull();
        assertThat(torneo.getCompromisoHash()).isNull();
        assertThat(torneo.getListaHash()).hasSize(64);
    }

    // --- ayudas -------------------------------------------------------------------------------------

    private Torneo cerrar(MotivoCierre motivo, Instant ahora) {
        return cerrar(motivo, ahora, false);
    }

    private Torneo cerrar(MotivoCierre motivo, Instant ahora, boolean anticipado) {
        Torneo torneo = torneo(Formato.GRUPOS_Y_ELIMINACION);
        cierre(ahora, anticipado).cerrar(torneo, motivo, motivo == MotivoCierre.MANUAL ? 1L : null);
        assertThat(torneo.getListaSelladaEn()).isEqualTo(ahora);
        return torneo;
    }

    private CierreInscripcion cierre(Instant ahora, boolean anticipado) {
        CierreInscripcion cierre = new CierreInscripcion(mock(InscripcionRepository.class), mock(NominaRepository.class),
                mock(AuditoriaRepository.class), mock(UsuarioRepository.class), mock(TorneoRepository.class), drand,
                Clock.fixed(ahora, ZoneOffset.UTC));
        ReflectionTestUtils.setField(cierre, "anticipado", anticipado);
        return cierre;
    }

    private static Torneo torneo(Formato formato) {
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", 7L);
        torneo.setFormato(formato);
        torneo.setCierreInscripcionEn(CIERRE_ANUNCIADO);
        return torneo;
    }

    private static long ronda(Instant instante) {
        return (instante.getEpochSecond() - GENESIS) / 3 + 1;
    }

    private static Instant salida(long ronda) {
        return Instant.ofEpochSecond(GENESIS + (ronda - 1) * 3);
    }
}
