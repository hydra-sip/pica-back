package com.hydra.pica.plataforma_pica.torneo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Formato;
import com.hydra.pica.plataforma_pica.torneo.domain.ReglasGrupos;
import com.hydra.pica.plataforma_pica.torneo.domain.Modalidad;
import com.hydra.pica.plataforma_pica.torneo.domain.TipoParticipante;
import com.hydra.pica.plataforma_pica.torneo.dto.InformacionTorneoRequest;
import com.hydra.pica.plataforma_pica.torneo.dto.TorneoInformacion;
import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.PersonaRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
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
 * Pasos 1 y 2 del asistente de crear torneo (HU-201, PICA-199) contra Postgres, con V18: un torneo en BORRADOR se
 * guarda incompleto y fuera de BORRADOR la base exige lo que antes era NOT NULL. Cada test hace rollback al terminar.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class TorneoServiceIntegracionTest {

    private static final Instant EN_UNA_SEMANA = Instant.now().plus(7, ChronoUnit.DAYS);
    private static final Instant EN_DOS_SEMANAS = Instant.now().plus(14, ChronoUnit.DAYS);
    private static final Instant EN_UN_MES = Instant.now().plus(30, ChronoUnit.DAYS);

    @Autowired private TorneoService torneoService;
    @Autowired private UsuarioRepository usuarioRepository;
    @Autowired private PersonaRepository personaRepository;
    @Autowired private JdbcTemplate jdbc;

    private Long organizador;
    private Long otro;

    @BeforeEach
    void usuarios() {
        organizador = usuario("org_torneo").getId();
        otro = usuario("otro_torneo").getId();
    }

    // --- alta y modificación ------------------------------------------------

    @Test
    void creaUnBorradorSoloConNombreYDisciplina() {
        TorneoInformacion torneo = torneoService.crear(organizador, minimo());

        assertThat(torneo.id()).isNotNull();
        assertThat(torneo.estado()).isEqualTo(EstadoTorneo.BORRADOR);
        assertThat(torneo.pasoPendiente()).isEqualTo(1);
        assertThat(torneo.nombre()).isEqualTo("Apertura F5");
        assertThat(torneo.disciplina()).isEqualTo("Fútbol 5");
        assertThat(torneo.formato()).isEqualTo(Formato.ELIMINACION_DIRECTA);
        assertThat(torneo.modalidad()).isNull();
        assertThat(torneo.fechaInicio()).isNull();
        assertThat(torneo.cupoMaximo()).isNull();
        assertThat(torneo.canchas()).isEmpty();
        assertThat(torneo.creadoEn()).isNotNull();
    }

    @Test
    void guardaLosPasosUnoYDosYLosDevuelveAlVerlo() {
        TorneoInformacion creado = torneoService.crear(organizador, completo());

        TorneoInformacion visto = torneoService.detalle(organizador, creado.id());
        assertThat(visto.pasoPendiente()).isEqualTo(3);
        assertThat(visto.modalidad()).isEqualTo(Modalidad.PRESENCIAL);
        assertThat(visto.tipoParticipante()).isEqualTo(TipoParticipante.EQUIPO);
        assertThat(visto.sede()).isEqualTo("Club Mercedes");
        assertThat(visto.canchas()).containsExactly("Cancha 1", "Cancha 2");
        assertThat(visto.fechaInicio().truncatedTo(ChronoUnit.MICROS)).isEqualTo(EN_DOS_SEMANAS.truncatedTo(ChronoUnit.MICROS));
        assertThat(visto.cierreInscripcionEn().truncatedTo(ChronoUnit.MICROS)).isEqualTo(EN_UNA_SEMANA.truncatedTo(ChronoUnit.MICROS));
        assertThat(visto.reglamentoTexto()).isEqualTo("Dos tiempos de 20 minutos");
        assertThat(visto.cupoMaximo()).isEqualTo(16);
        assertThat(visto.cupoMinimo()).isEqualTo(12);
        assertThat(visto.tamanioEquipo()).isEqualTo(5);
        assertThat(visto.nominaMaxima()).isEqualTo(10);
    }

    @Test
    void actualizarReemplazaLosDatosYLasCanchas() {
        TorneoInformacion creado = torneoService.crear(organizador, completo());

        TorneoInformacion actualizado = torneoService.actualizarInformacion(organizador, creado.id(),
                conCanchas(List.of("Cancha 3")));

        assertThat(actualizado.canchas()).containsExactly("Cancha 3");
        assertThat(actualizado.modificadoEn()).isNotNull();
    }

    // --- canchas -------------------------------------------------------------

    @Test
    void lasCanchasSonDeLaSedeYSeReusan() {
        torneoService.crear(organizador, completo());
        TorneoInformacion segundo = torneoService.crear(otro, new InformacionTorneoRequest("Clausura F5", "Fútbol 5",
                null, null, Modalidad.PRESENCIAL, null, "club mercedes", List.of("cancha 1", "Cancha 4", "CANCHA 4"),
                null, null, null, null, null, null, null, null));

        assertThat(segundo.canchas()).containsExactly("Cancha 1", "Cancha 4");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cancha WHERE lower(sede) = 'club mercedes'", Integer.class))
                .isEqualTo(3);
        assertThat(torneoService.opciones("Club Mercedes").canchas()).containsExactly("Cancha 1", "Cancha 2", "Cancha 4");
    }

    // --- dueño y estado -----------------------------------------------------

    @Test
    void elTorneoDeOtroOrganizadorNoExiste() {
        Long id = torneoService.crear(organizador, minimo()).id();

        assertThatThrownBy(() -> torneoService.detalle(otro, id))
                .isInstanceOf(ApiException.class)
                .extracting("codigo").isEqualTo(CodigoError.TORNEO_NO_ENCONTRADO);
        assertThatThrownBy(() -> torneoService.actualizarInformacion(otro, id, minimo()))
                .isInstanceOf(ApiException.class)
                .extracting("codigo").isEqualTo(CodigoError.TORNEO_NO_ENCONTRADO);
    }

    @Test
    void laBaseExigeElTorneoCompletoFueraDeBorrador() {
        Long id = torneoService.crear(organizador, minimo()).id();

        assertThatThrownBy(() -> jdbc.update("UPDATE torneo SET estado = 'INSCRIPCION_ABIERTA' WHERE id = ?", id))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_torneo_completo_fuera_de_borrador");
    }

    @Test
    void organizanTorneosElOrganizadorElAdministradorYElSuperUsuario() {
        assertThat(jdbc.queryForList("""
                SELECT r.nombre FROM rol r
                JOIN rol_permiso rp ON rp.rol_id = r.id
                JOIN permiso p ON p.id = rp.permiso_id
                WHERE p.codigo = 'TORNEO_GESTIONAR' ORDER BY r.nombre""", String.class))
                .containsExactly("ADMINISTRADOR", "ORGANIZADOR", "SUPER_USUARIO");
    }

    // --- fase de grupos (CR-02) -----------------------------------------------

    @Test
    void conGruposSinReglasTomaLasDeFede() {
        TorneoInformacion torneo = torneoService.crear(organizador, conGrupos(null, 16, 12));

        assertThat(torneo.formato()).isEqualTo(Formato.GRUPOS_Y_ELIMINACION);
        assertThat(torneo.reglasGrupos()).isEqualTo(new ReglasGrupos(4, 2, 3, 1));
    }

    // --- helpers --------------------------------------------------------------

    private static InformacionTorneoRequest minimo() {
        return new InformacionTorneoRequest("Apertura F5", "Fútbol 5", null, null, null, null, null, null, null, null,
                null, null, null, null, null, null);
    }

    private static InformacionTorneoRequest completo() {
        return conCanchas(List.of("Cancha 1", "Cancha 2"));
    }

    private static InformacionTorneoRequest conCanchas(List<String> canchas) {
        return new InformacionTorneoRequest(" Apertura F5 ", "Fútbol 5", null, Formato.ELIMINACION_DIRECTA,
                Modalidad.PRESENCIAL, TipoParticipante.EQUIPO, "Club Mercedes", canchas, EN_DOS_SEMANAS, EN_UN_MES,
                EN_UNA_SEMANA, "Dos tiempos de 20 minutos", 16, 12, 5, 10);
    }

    private static InformacionTorneoRequest conGrupos(ReglasGrupos reglas, Integer maximo, Integer minimo) {
        return new InformacionTorneoRequest("Copa con grupos", "Fútbol 5", null, Formato.GRUPOS_Y_ELIMINACION, reglas,
                null, null, null, null, null, null, null, null, maximo, minimo, null, null, Map.of());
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
