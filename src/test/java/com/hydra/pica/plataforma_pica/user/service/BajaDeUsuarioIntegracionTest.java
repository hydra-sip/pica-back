package com.hydra.pica.plataforma_pica.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.partido.dto.BracketTorneo;
import com.hydra.pica.plataforma_pica.partido.dto.GruposTorneo;
import com.hydra.pica.plataforma_pica.partido.service.TablaGruposService;
import com.hydra.pica.plataforma_pica.partido.service.TorneoConGruposBase;
import com.hydra.pica.plataforma_pica.torneo.service.TorneoPublicoService;
import com.hydra.pica.plataforma_pica.user.dto.LoginRequest;
import com.hydra.pica.plataforma_pica.user.repository.PermisoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * La baja lógica de un usuario (PICA-503): lo que ya hizo sigue mostrándose con su nombre, pero él no puede entrar ni
 * aparece en los listados ni en las búsquedas. Antes, la llave y los grupos de un torneo donde había jugado daban 500.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class BajaDeUsuarioIntegracionTest extends TorneoConGruposBase {

    @Autowired private UsuarioEdicionService usuarioEdicionService;
    @Autowired private UsuarioAdminService usuarioAdminService;
    @Autowired private TablaGruposService tablaGruposService;
    @Autowired private TorneoPublicoService torneoPublicoService;
    @Autowired private AuthService authService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private PermisoRepository permisoRepository;

    private Long jugador;

    @BeforeEach
    void sorteado() {
        List<Long> inscriptos = inscribir(8);
        jugador = jdbc.queryForObject("SELECT usuario_id FROM inscripcion WHERE id = ?", Long.class,
                inscriptos.getFirst());
        cerrar();
        bracketService.generar(organizador, torneo);
        entityManager.flush();
        entityManager.clear();
    }

    @Test
    void losGruposSiguenMostrandoAlJugadorDadoDeBaja() {
        darDeBaja(jugador);

        GruposTorneo grupos = tablaGruposService.ver(torneo);

        assertThat(grupos.grupos()).flatExtracting(GruposTorneo.Grupo::tabla)
                .extracting(GruposTorneo.Fila::nombre).hasSize(8).contains("jugador_grupos_0 Test");
    }

    @Test
    void laLlaveYLasInscripcionesSiguenAndandoConUnJugadorDadoDeBaja() {
        darDeBaja(jugador);

        BracketTorneo llave = bracketService.ver(torneo);

        assertThat(llave.rondas()).extracting(r -> r.nombre()).containsExactly("Semifinal", "Final");
        assertThat(inscripcionTorneoService.listar(organizador, torneo, null, PageRequest.of(0, 20)))
                .hasSize(8);
    }

    @Test
    void elArbitroDadoDeBajaNoRompeElTorneo() {
        darDeBaja(arbitro);

        assertThat(tablaGruposService.ver(torneo).grupos()).hasSize(2);
        assertThat(bracketService.ver(torneo).rondas()).hasSize(2);
    }

    @Test
    void elDadoDeBajaNoSeEncuentraNiApareceEnElListado() {
        darDeBaja(jugador);

        assertThat(usuarioRepository.findById(jugador)).isEmpty();
        assertThat(usuarioRepository.findByUsernameIgnoreCase("jugador_grupos_0")).isEmpty();
        assertThat(usuarioRepository.findByEmailIgnoreCase("jugador_grupos_0@example.com")).isEmpty();
        assertThat(usuarioAdminService.listar("jugador_grupos_0", null, null, false, PageRequest.of(0, 20)))
                .isEmpty();
        assertThat(usuarioAdminService.listar("jugador_grupos_0", null, null, true, PageRequest.of(0, 20)))
                .singleElement().satisfies(u -> assertThat(u.eliminado()).isTrue());
    }

    @Test
    void laFichaPublicaSigueConElOrganizadorDadoDeBaja() {
        String slug = jdbc.queryForObject("SELECT slug FROM torneo WHERE id = ?", String.class, torneo);
        darDeBaja(organizador);

        assertThat(torneoPublicoService.detallePublico(slug).id()).isEqualTo(torneo);
    }

    @Test
    void elDadoDeBajaNoPuedeEntrar() {
        jdbc.update("UPDATE usuario SET password_hash = ? WHERE id = ?", passwordEncoder.encode("Clave-Segura-1"),
                jugador);
        LoginRequest login = new LoginRequest("jugador_grupos_0", "Clave-Segura-1");
        assertThat(authService.login(login, "test").accessToken()).isNotBlank();

        darDeBaja(jugador);

        assertThatThrownBy(() -> authService.login(login, "test")).isInstanceOf(ApiException.class);
    }

    /** Lo que se mete en el token al renovarlo: un dado de baja se queda sin permisos. */
    @Test
    void elDadoDeBajaSeQuedaSinPermisos() {
        assertThat(permisoRepository.findCodigosByUsuarioId(jugador)).isNotEmpty();

        darDeBaja(jugador);

        assertThat(permisoRepository.findCodigosByUsuarioId(jugador)).isEmpty();
    }

    private void darDeBaja(Long usuario) {
        usuarioEdicionService.eliminar(usuario);
        entityManager.flush();
        entityManager.clear();
    }
}
