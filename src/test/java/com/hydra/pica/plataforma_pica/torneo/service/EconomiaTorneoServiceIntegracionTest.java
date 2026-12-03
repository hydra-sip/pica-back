package com.hydra.pica.plataforma_pica.torneo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.torneo.dto.EconomiaTorneo;
import com.hydra.pica.plataforma_pica.torneo.dto.EconomiaTorneoRequest;
import com.hydra.pica.plataforma_pica.torneo.dto.GastoDetalle;
import com.hydra.pica.plataforma_pica.torneo.dto.GastoRequest;
import com.hydra.pica.plataforma_pica.torneo.dto.InformacionTorneoRequest;
import com.hydra.pica.plataforma_pica.torneo.dto.ResumenEconomico;
import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.PersonaRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * Paso 3 del asistente (HU-601, PICA-203) contra Postgres, con V19: los premios por puesto y los gastos previstos
 * guardados, el CHECK del gasto pagado y el resumen con la suma de la base. Las validaciones están en
 * EconomiaTorneoServiceTest. Cada test hace rollback al terminar.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class EconomiaTorneoServiceIntegracionTest {

    @Autowired private EconomiaTorneoService economiaService;
    @Autowired private TorneoService torneoService;
    @Autowired private UsuarioRepository usuarioRepository;
    @Autowired private PersonaRepository personaRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    private Long organizador;
    private Long torneo;

    @BeforeEach
    void escenario() {
        organizador = usuario("org_eco").getId();
        torneo = conCupo(16);
    }

    // --- esquema económico --------------------------------------------------

    @Test
    void guardaElEsquemaConLosGastosAdministrativosAparte() {
        EconomiaTorneo economia = economiaService.actualizarEconomia(organizador, torneo,
                request("20000", "60", "25", "15")).economia();

        assertThat(economia.valorInscripcion()).isEqualByComparingTo("20000");
        assertThat(economia.moneda()).isEqualTo("ARS");
        // el 10 % vigente de la plataforma, que paga aparte quien se inscribe
        assertThat(economia.pctGastosAdministrativos()).isEqualByComparingTo("10");
        assertThat(economia.gastosAdministrativos()).isEqualByComparingTo("2000");
        assertThat(economia.totalAPagar()).isEqualByComparingTo("22000");
        assertThat(economia.premios()).extracting(EconomiaTorneo.PremioPuesto::puesto).containsExactly(1, 2, 3);
        assertThat(torneoService.detalle(organizador, torneo).economia().premios()).hasSize(3);
    }

    @Test
    void enBorradorLosPremiosPuedenSumarMenosYSeReemplazan() {
        economiaService.actualizarEconomia(organizador, torneo, request("20000", "60", "25", "15"));
        assertThat(premios(economiaService.actualizarEconomia(organizador, torneo,
                request("20000", "70")).economia())).containsExactly("70");
        assertThat(premios(economiaService.actualizarEconomia(organizador, torneo,
                request("20000", "50", "30", "10", "10")).economia()))
                .containsExactly("50", "30", "10", "10");
    }

    // --- gastos ---------------------------------------------------------------

    @Test
    void losGastosSeNumeranDentroDelTorneoYSeEditan() {
        GastoDetalle arbitros = economiaService.agregarGasto(organizador, torneo, gasto("Honorarios árbitros", "20000"));
        GastoDetalle alquiler = economiaService.agregarGasto(organizador, torneo, gasto("Alquiler", "30000"));
        assertThat(arbitros.gastoId()).isEqualTo(1);
        assertThat(alquiler.gastoId()).isEqualTo(2);

        economiaService.modificarGasto(organizador, torneo, 2, gasto(" Alquiler de canchas ", "35000"));
        economiaService.eliminarGasto(organizador, torneo, 1);
        GastoDetalle luz = economiaService.agregarGasto(organizador, torneo, gasto("Luz", "5000"));

        assertThat(economiaService.gastos(organizador, torneo))
                .extracting(GastoDetalle::gastoId, GastoDetalle::descripcion)
                .containsExactly(tuple(2, "Alquiler de canchas"),
                        tuple(3, "Luz"));
        assertThat(luz.gastoId()).isEqualTo(3);
    }

    @Test
    void unGastoPagadoNecesitaBeneficiarioYComprobante() {
        economiaService.agregarGasto(organizador, torneo, gasto("Alquiler", "30000"));
        entityManager.flush();

        assertThatThrownBy(() -> jdbc.update("UPDATE gasto SET monto_abonado = 30000 WHERE torneo_id = ?", torneo))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_gasto_pagado");
    }

    // --- resumen --------------------------------------------------------------

    @Test
    void elResumenDaLasCuentasDelWireframe() {
        economiaService.actualizarEconomia(organizador, torneo, request("20000", "60", "25", "15"));
        economiaService.agregarGasto(organizador, torneo, gasto("Honorarios árbitros", "20000"));
        economiaService.agregarGasto(organizador, torneo, gasto("Alquiler", "30000"));

        ResumenEconomico resumen = economiaService.resumen(organizador, torneo);

        // 16 × 20.000, entero al pozo, menos 50.000 de gastos; los gastos administrativos se pagan aparte
        assertThat(resumen.recaudacion()).isEqualByComparingTo("320000");
        assertThat(resumen.gastos()).isEqualByComparingTo("50000");
        assertThat(resumen.pozoNeto()).isEqualByComparingTo("270000");
        assertThat(resumen.premios()).extracting(p -> p.monto().stripTrailingZeros().toPlainString())
                .containsExactly("162000", "67500", "40500");
        assertThat(resumen.pctGastosAdministrativos()).isEqualByComparingTo("10");
        assertThat(resumen.gastosAdministrativos()).isEqualByComparingTo("2000");
        assertThat(resumen.totalAPagar()).isEqualByComparingTo("22000");
    }

    // --- helpers --------------------------------------------------------------

    private Long conCupo(int cupo) {
        return torneoService.crear(organizador, new InformacionTorneoRequest("Apertura F5", "Fútbol 5", null, null, null,
                null, null, null, null, null, null, null, cupo, 2, null, null)).id();
    }

    private static EconomiaTorneoRequest request(String valor, String... premios) {
        return new EconomiaTorneoRequest(new BigDecimal(valor), Arrays.stream(premios).map(BigDecimal::new).toList());
    }

    private static GastoRequest gasto(String descripcion, String monto) {
        return new GastoRequest(descripcion, new BigDecimal(monto));
    }

    private static List<String> premios(EconomiaTorneo economia) {
        return economia.premios().stream().map(p -> p.pct().stripTrailingZeros().toPlainString()).toList();
    }

    private Usuario usuario(String nombre) {
        Persona persona = new Persona();
        persona.setNombres(nombre);
        persona.setApellidos("Test");
        persona.setEstado(EstadoGeneral.ACTIVO);
        persona = personaRepository.save(persona);

        Usuario usuario = new Usuario();
        usuario.setUsername(nombre);
        usuario.setEmail(nombre + "@example.com");
        usuario.setEstado(EstadoUsuario.ACTIVO);
        usuario.setEmailVerificado(true);
        usuario.setPersona(persona);
        return usuarioRepository.save(usuario);
    }
}
