package com.hydra.pica.plataforma_pica.billetera.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.billetera.domain.Billetera;
import com.hydra.pica.plataforma_pica.billetera.domain.Custodia;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoCustodia;
import com.hydra.pica.plataforma_pica.billetera.domain.Movimiento;
import com.hydra.pica.plataforma_pica.billetera.domain.TipoMovimiento;
import com.hydra.pica.plataforma_pica.billetera.dto.RepartoLiquidacion;
import com.hydra.pica.plataforma_pica.billetera.dto.RepartoLiquidacion.Linea;
import com.hydra.pica.plataforma_pica.billetera.dto.RepartoLiquidacion.Origen;
import com.hydra.pica.plataforma_pica.billetera.repository.CustodiaRepository;
import com.hydra.pica.plataforma_pica.billetera.repository.MovimientoRepository;
import com.hydra.pica.plataforma_pica.billetera.service.Acreditacion.Rol;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.equipo.domain.Equipo;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * El reparto de la liquidación para el organizador (HU-606): cada línea sale de un movimiento y su referencia. El
 * organizador 1 tiene el torneo 3 y la rifa 5.
 */
@ExtendWith(MockitoExtension.class)
class RepartoLiquidacionServiceTest {

    private static final Long ORGANIZADOR = 1L;
    private static final Instant LIQUIDADO_EN = Instant.parse("2026-11-30T20:00:00Z");

    @Mock private TorneoRepository torneoRepository;
    @Mock private RifaRepository rifaRepository;
    @Mock private CustodiaRepository custodiaRepository;
    @Mock private MovimientoRepository movimientoRepository;

    @InjectMocks private RepartoLiquidacionService repartoLiquidacionService;

    private long ids = 100;

    @Test
    void laLiquidacionTraeUnaLineaPorIntegranteQueCobraConSuEquipo() {
        Inscripcion equipo = inscripcionDeEquipo("Los Lineales", 1);
        delTorneo(EstadoCustodia.LIBERADA, List.of(
                movimiento(TipoMovimiento.PREMIO, "liq-t3-premio-9-u11", usuario("Ana", "ana"), equipo, "500.00"),
                movimiento(TipoMovimiento.PREMIO, "liq-t3-premio-9-u12", usuario("Beto", "beto"), equipo, "500.00"),
                movimiento(TipoMovimiento.LIQUIDACION, "liq-t3-plataforma", null, null, "100.00")));

        RepartoLiquidacion reparto = repartoLiquidacionService.delTorneo(ORGANIZADOR, 3L);

        assertThat(reparto.liquidado()).isTrue();
        assertThat(reparto.liquidadoEn()).isEqualTo(LIQUIDADO_EN);
        assertThat(reparto.total()).isEqualByComparingTo("1100.00");
        assertThat(reparto.lineas()).extracting(Linea::rol, Linea::origen, Linea::puesto, Linea::beneficiarioUsername,
                        Linea::equipoNombre)
                .containsExactly(
                        tuple(Rol.PREMIO, Origen.TORNEO, 1, "ana", "Los Lineales"),
                        tuple(Rol.PREMIO, Origen.TORNEO, 1, "beto", "Los Lineales"),
                        tuple(Rol.PLATAFORMA, Origen.TORNEO, null, null, null));
        assertThat(reparto.lineas().getFirst().beneficiarioNombre()).isEqualTo("Ana Test");
    }

    @Test
    void elOrganizadorYElArbitroTienenSuPropiaLinea() {
        delTorneo(EstadoCustodia.LIBERADA, List.of(
                movimiento(TipoMovimiento.LIQUIDACION, "liq-t3-organizador", usuario("Org", "org"), null, "500.00"),
                movimiento(TipoMovimiento.HONORARIO, "liq-t3-honorario-2", usuario("Juez", "juez"), null, "300.00")));

        assertThat(repartoLiquidacionService.delTorneo(ORGANIZADOR, 3L).lineas()).extracting(Linea::rol)
                .containsExactly(Rol.ORGANIZADOR, Rol.HONORARIO);
    }

    @Test
    void unTorneoSinLiquidarNoMuestraFechaNiLineas() {
        delTorneo(EstadoCustodia.RETENIDA, List.of());

        RepartoLiquidacion reparto = repartoLiquidacionService.delTorneo(ORGANIZADOR, 3L);

        assertThat(reparto).isEqualTo(new RepartoLiquidacion(false, null, BigDecimal.ZERO, "ARS", List.of()));
    }

    @Test
    void elRepartoDelTorneoSumaLoQueLeAportoSuRifa() {
        Rifa rifa = rifa(EstadoRifa.LIQUIDADA);
        delTorneo(EstadoCustodia.LIBERADA, List.of(), rifa);
        when(movimientoRepository.deLaLiquidacion("liq-r5-aporte-%")).thenReturn(List.of(movimiento(
                TipoMovimiento.PREMIO, "liq-r5-aporte-premio-9", usuario("Ana", "ana"), inscripcion(1), "300.00")));

        RepartoLiquidacion reparto = repartoLiquidacionService.delTorneo(ORGANIZADOR, 3L);

        assertThat(reparto.lineas()).singleElement().satisfies(linea -> {
            assertThat(linea.origen()).isEqualTo(Origen.APORTE_RIFA);
            assertThat(linea.puesto()).isEqualTo(1);
        });
        assertThat(reparto.total()).isEqualByComparingTo("300.00");
    }

    @Test
    void enLaRifaElPuestoSaleDeLaReferenciaYLaFechaEsLaDeSusPremios() {
        Rifa rifa = rifa(EstadoRifa.LIQUIDADA);
        when(rifaRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(5L, ORGANIZADOR)).thenReturn(Optional.of(rifa));
        Movimiento premio = movimiento(TipoMovimiento.PREMIO, "liq-r5-premio-2", usuario("Beto", "beto"), null,
                "480.00");
        Movimiento plataforma = movimiento(TipoMovimiento.LIQUIDACION, "liq-r5-plataforma", null, null, "150.00");
        // el aporte al torneo se puede acreditar antes, al liquidarse el torneo: no cuenta para la fecha
        Movimiento aporte = movimiento(TipoMovimiento.PREMIO, "liq-r5-aporte-premio-9", usuario("Ana", "ana"),
                inscripcion(1), "300.00");
        ReflectionTestUtils.setField(aporte, "creadoEn", LIQUIDADO_EN.minusSeconds(3600));
        when(movimientoRepository.deLaLiquidacion("liq-r5-%")).thenReturn(List.of(aporte, premio, plataforma));

        RepartoLiquidacion reparto = repartoLiquidacionService.deLaRifa(ORGANIZADOR, 5L);

        assertThat(reparto.liquidado()).isTrue();
        assertThat(reparto.liquidadoEn()).isEqualTo(LIQUIDADO_EN);
        assertThat(reparto.lineas()).extracting(Linea::rol, Linea::origen, Linea::puesto)
                .containsExactly(
                        tuple(Rol.PREMIO, Origen.RIFA, 2),
                        tuple(Rol.PLATAFORMA, Origen.RIFA, null),
                        tuple(Rol.PREMIO, Origen.APORTE_RIFA, 1));
        assertThat(reparto.total()).isEqualByComparingTo("930.00");
    }

    @Test
    void unaRifaSinLiquidarNoTieneFecha() {
        when(rifaRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(5L, ORGANIZADOR))
                .thenReturn(Optional.of(rifa(EstadoRifa.SORTEADA)));
        when(movimientoRepository.deLaLiquidacion("liq-r5-%")).thenReturn(List.of());

        RepartoLiquidacion reparto = repartoLiquidacionService.deLaRifa(ORGANIZADOR, 5L);

        assertThat(reparto.liquidado()).isFalse();
        assertThat(reparto.liquidadoEn()).isNull();
    }

    @Test
    void elRepartoDeOtroOrganizadorNoExiste() {
        when(torneoRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(3L, 7L)).thenReturn(Optional.empty());
        when(rifaRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(5L, 7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> repartoLiquidacionService.delTorneo(7L, 3L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.TORNEO_NO_ENCONTRADO);
                });
        assertThatThrownBy(() -> repartoLiquidacionService.deLaRifa(7L, 5L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.RIFA_NO_ENCONTRADA);
                });
    }

    // --- ayudas -------------------------------------------------------------------------------------

    private void delTorneo(EstadoCustodia estado, List<Movimiento> movimientos, Rifa... rifas) {
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", 3L);
        Custodia custodia = new Custodia();
        custodia.setEstado(estado);
        custodia.setLiberadaEn(estado == EstadoCustodia.LIBERADA ? LIQUIDADO_EN : null);
        when(torneoRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(3L, ORGANIZADOR))
                .thenReturn(Optional.of(torneo));
        when(custodiaRepository.findByTorneoId(3L)).thenReturn(Optional.of(custodia));
        when(movimientoRepository.deLaLiquidacion("liq-t3-%")).thenReturn(movimientos);
        when(rifaRepository.findByTorneoIdAndEliminadoEnIsNull(3L)).thenReturn(List.of(rifas));
    }

    private static Rifa rifa(EstadoRifa estado) {
        Rifa rifa = new Rifa();
        ReflectionTestUtils.setField(rifa, "id", 5L);
        rifa.setEstado(estado);
        return rifa;
    }

    private static Usuario usuario(String nombre, String username) {
        Persona persona = new Persona();
        persona.setNombres(nombre);
        persona.setApellidos("Test");
        Usuario usuario = new Usuario();
        usuario.setUsername(username);
        usuario.setPersona(persona);
        return usuario;
    }

    private static Inscripcion inscripcion(int posicion) {
        Inscripcion inscripcion = new Inscripcion();
        inscripcion.setPosicion(posicion);
        return inscripcion;
    }

    private static Inscripcion inscripcionDeEquipo(String nombre, int posicion) {
        Equipo equipo = new Equipo();
        equipo.setNombre(nombre);
        Inscripcion inscripcion = inscripcion(posicion);
        inscripcion.setEquipo(equipo);
        return inscripcion;
    }

    /** Un movimiento confirmado de la billetera de ese usuario (null: la de la plataforma), con ids crecientes. */
    private Movimiento movimiento(TipoMovimiento tipo, String referencia, Usuario usuario, Inscripcion inscripcion,
                                  String monto) {
        Movimiento movimiento = new Movimiento();
        ReflectionTestUtils.setField(movimiento, "id", ids++);
        ReflectionTestUtils.setField(movimiento, "creadoEn", LIQUIDADO_EN);
        movimiento.setTipo(tipo);
        movimiento.setReferenciaExterna(referencia);
        movimiento.setBilletera(Billetera.nuevaPara(usuario));
        movimiento.setInscripcion(inscripcion);
        movimiento.setMonto(new BigDecimal(monto));
        return movimiento;
    }
}
