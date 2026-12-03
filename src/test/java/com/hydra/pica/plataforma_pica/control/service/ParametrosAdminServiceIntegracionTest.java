package com.hydra.pica.plataforma_pica.control.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.control.domain.ClaveParametro;
import com.hydra.pica.plataforma_pica.control.dto.ParametroDetalle;

import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.PersonaRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * El admin edita los parámetros (HU-702) contra Postgres: los valores de las migraciones, que lo guardado rige desde
 * ahora y la auditoría. Las validaciones y las reglas entre parámetros están en ParametrosAdminServiceTest. Cada test
 * hace rollback.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class ParametrosAdminServiceIntegracionTest {

    @Autowired private ParametrosAdminService parametrosAdminService;
    @Autowired private ParametrosPlataforma parametrosPlataforma;
    @Autowired private UsuarioRepository usuarioRepository;
    @Autowired private PersonaRepository personaRepository;
    @Autowired private JdbcTemplate jdbc;

    private Usuario admin;

    @BeforeEach
    void escenario() {
        Persona persona = new Persona();
        persona.setNombres("Ada");
        persona.setApellidos("Admin");
        persona.setEstado(EstadoGeneral.ACTIVO);
        Usuario usuario = new Usuario();
        usuario.setUsername("admin_param");
        usuario.setEmail("admin_param@example.com");
        usuario.setEstado(EstadoUsuario.ACTIVO);
        usuario.setEmailVerificado(true);
        usuario.setPersona(personaRepository.save(persona));
        admin = usuarioRepository.save(usuario);
    }

    @Test
    void listaTodosEnElOrdenDelAdminConSuUnidadYLosValoresDeLasMigraciones() {
        assertThat(parametrosAdminService.listar())
                .extracting(ParametroDetalle::clave, ParametroDetalle::unidad, p -> p.valor().stripTrailingZeros().toPlainString())
                .containsExactly(
                        tuple(ClaveParametro.GASTOS_ADMINISTRATIVOS, "10"),
                        tuple(ClaveParametro.GASTOS_ADMINISTRATIVOS_TOPE, "20"),
                        tuple(ClaveParametro.MARGEN_CIERRE_INICIO_MIN, "60"),
                        tuple(ClaveParametro.CHECKIN_DURACION_MAX_MIN, "60"),
                        tuple(ClaveParametro.RETIRO_MINIMO, "1000"),
                        tuple(ClaveParametro.RETIRO_MAXIMO, "500000"),
                        tuple(ClaveParametro.CANCELACION_GASTOS_TOPE, "20"),
                        tuple(ClaveParametro.FAIR_PLAY_INICIAL, "100"),
                        tuple(ClaveParametro.FAIR_PLAY_MAXIMO, "100"),
                        tuple(ClaveParametro.FAIR_PLAY_CHECKIN, "1"),
                        tuple(ClaveParametro.FAIR_PLAY_AUSENCIA, "10"),
                        tuple(ClaveParametro.FAIR_PLAY_SANCION_LEVE, "5"),
                        tuple(ClaveParametro.FAIR_PLAY_SANCION_MEDIA, "15"),
                        tuple(ClaveParametro.FAIR_PLAY_SANCION_GRAVE, "30"),
                        tuple(ClaveParametro.FRAUDE_RIFA_NUMEROS_MAX, "10"),
                        tuple(ClaveParametro.FRAUDE_RIFA_VENTANA_MIN, "30"),
                        tuple(ClaveParametro.FRAUDE_CARRUSEL_OPERACIONES_MIN, "4"),
                        tuple(ClaveParametro.FRAUDE_CARRUSEL_VENTANA_MIN, "60"),
                        tuple(ClaveParametro.FRAUDE_CANCELACIONES_MIN, "2"),
                        tuple(ClaveParametro.FRAUDE_OBJECIONES_MIN, "3"),
                        tuple(ClaveParametro.FRAUDE_CUENTAS_USUARIOS_MIN, "2"),
                        tuple(ClaveParametro.INDICE_ORGANIZADOR_INICIAL, "100"),
                        tuple(ClaveParametro.INDICE_ORGANIZADOR_CANCELACION, "15"),
                        tuple(ClaveParametro.INDICE_ORGANIZADOR_CANCELACION_CON_GASTOS, "30"));
        assertThat(parametrosAdminService.listar())
                .allSatisfy(p -> {
                    assertThat(p.descripcion()).isNotBlank();
                    assertThat(p.modificadoPor()).isEqualTo("SISTEMA");
                });
    }

    @Test
    void conValoresCorrectosSeGuardanYRigenDesdeAhora() {
        List<ParametroDetalle> guardados = parametrosAdminService.actualizar(admin.getId(), Map.of(
                "GASTOS_ADMINISTRATIVOS", new BigDecimal("12.5"),
                "CHECKIN_DURACION_MAX_MIN", BigDecimal.valueOf(30),
                "RETIRO_MAXIMO", BigDecimal.valueOf(250000)));

        assertThat(parametrosPlataforma.gastosAdministrativos()).isEqualByComparingTo("12.5");
        assertThat(parametrosPlataforma.checkinDuracionMaxima()).isEqualTo(Duration.ofMinutes(30));
        assertThat(parametrosPlataforma.retiroMaximo()).isEqualByComparingTo("250000");
        assertThat(guardados).filteredOn(p -> p.clave().equals("GASTOS_ADMINISTRATIVOS")).singleElement()
                .satisfies(p -> {
                    assertThat(p.modificadoPor()).isEqualTo("admin_param");
                    assertThat(p.modificadoEn()).isNotNull();
                });
        assertThat(guardados).filteredOn(p -> p.clave().equals("MARGEN_CIERRE_INICIO_MIN")).singleElement()
                .extracting(ParametroDetalle::modificadoPor).isEqualTo("SISTEMA");
    }

    @Test
    void cadaCambioQuedaEnLaAuditoriaConElValorAnteriorYElNuevo() {
        parametrosAdminService.actualizar(admin.getId(), Map.of(
                "GASTOS_ADMINISTRATIVOS", BigDecimal.valueOf(15),
                "MARGEN_CIERRE_INICIO_MIN", BigDecimal.valueOf(60)));

        assertThat(jdbc.queryForList("""
                SELECT usuario_id, accion, entidad_id, (detalle ->> 'anterior')::numeric AS anterior,
                       (detalle ->> 'nuevo')::numeric AS nuevo
                FROM auditoria WHERE entidad = 'PARAMETRO'"""))
                .singleElement()
                .satisfies(fila -> {
                    assertThat(fila.get("usuario_id")).isEqualTo(admin.getId());
                    assertThat(fila.get("accion")).isEqualTo("MODIFICACION");
                    assertThat(fila.get("entidad_id")).isEqualTo("GASTOS_ADMINISTRATIVOS");
                    assertThat((BigDecimal) fila.get("anterior")).isEqualByComparingTo("10");
                    assertThat((BigDecimal) fila.get("nuevo")).isEqualByComparingTo("15");
                });
    }

    private static Tuple tuple(ClaveParametro clave, String valor) {
        return Tuple.tuple(clave.name(), clave.unidad(), valor);
    }
}
