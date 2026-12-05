package com.hydra.pica.plataforma_pica;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import com.hydra.pica.plataforma_pica.common.email.EmailService;
import com.hydra.pica.plataforma_pica.rifa.dto.RifaSorteadaResumen;
import com.hydra.pica.plataforma_pica.rifa.service.RifaPublicaService;
import com.hydra.pica.plataforma_pica.torneo.dto.TorneoResumen;
import com.hydra.pica.plataforma_pica.torneo.service.TorneoPublicoService;
import com.hydra.pica.plataforma_pica.user.dto.Me;
import com.hydra.pica.plataforma_pica.user.service.PerfilService;
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

/**
 * Las páginas que listan cosas hacen una cantidad fija de consultas, sin una por elemento (PICA-554): en producción cada
 * ida y vuelta a la base tarda unos 140 ms. Cada test arma varios elementos distintos y cuenta las consultas con las
 * estadísticas de Hibernate.
 */
@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@ActiveProfiles("dev")
@Import({TestcontainersConfiguration.class, EscenarioTorneo.class})
@Transactional
class ConsultasPorPaginaIntegracionTest {

    @Autowired private TorneoPublicoService torneoPublicoService;
    @Autowired private PerfilService perfilService;
    @Autowired private RifaPublicaService rifaPublicaService;
    @Autowired private EscenarioTorneo escenario;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;
    @MockitoBean private EmailService emailService;

    /** Tres torneos en curso, cada uno de un organizador distinto. */
    private final List<Long> torneos = new ArrayList<>();

    @BeforeEach
    void tresOrganizadores() {
        Long arbitro = escenario.usuario("juez_paginas", "ARBITRO").getId();
        for (int i = 0; i < 3; i++) {
            Long organizador = escenario.usuario("org_paginas_" + i, "ORGANIZADOR").getId();
            torneos.add(escenario.individualEnCurso(organizador, arbitro, "Copa Páginas " + i, "jug_pag_" + i + "_", 2));
        }
    }

    @Test
    void elListadoPublicoDeTorneosNoPideCadaOrganizador() {
        Page<TorneoResumen>[] pagina = new Page[1];

        long consultas = consultas(() -> pagina[0] = torneoPublicoService.listarPublicos(null, null, null, null,
                PageRequest.of(0, 20)));

        // la página con el organizador, el total, las inscripciones y los gastos
        assertThat(consultas).isLessThanOrEqualTo(4);
        assertThat(pagina[0].getContent()).filteredOn(t -> torneos.contains(t.id()))
                .extracting(t -> t.organizador().nombreCompleto())
                .containsExactlyInAnyOrder("org_paginas_0 Test", "org_paginas_1 Test", "org_paginas_2 Test");
    }

    @Test
    void elPerfilPropioNoPideCadaRol() {
        Long usuario = escenario.usuario("varios_roles", "ORGANIZADOR").getId();
        jdbc.update("INSERT INTO usuario_rol (usuario_id, rol_id) SELECT ?, id FROM rol WHERE nombre IN (?, ?)",
                usuario, "PARTICIPANTE", "ARBITRO");
        Me[] me = new Me[1];

        long consultas = consultas(() -> me[0] = perfilService.obtener(usuario));

        // el usuario con su persona y sus roles, y los permisos
        assertThat(consultas).isLessThanOrEqualTo(2);
        assertThat(me[0].roles()).hasSize(3);
        assertThat(me[0].persona().nombres()).isEqualTo("varios_roles");
    }

    @Test
    void lasRifasSorteadasNoPidenCadaTorneo() {
        for (Long torneo : torneos) {
            rifaDelTorneo(torneo, "SORTEADA");
        }
        Page<RifaSorteadaResumen>[] pagina = new Page[1];

        long consultas = consultas(() -> pagina[0] = rifaPublicaService.listarSorteadas(PageRequest.of(0, 20)));

        // la página con el torneo y el total
        assertThat(consultas).isLessThanOrEqualTo(2);
        assertThat(pagina[0].getContent()).hasSizeGreaterThanOrEqualTo(3);
    }

    /** Una rifa del organizador del torneo, en {@code estado}, con la venta de la semana pasada y un premio. */
    private Long rifaDelTorneo(Long torneo, String estado) {
        Long rifa = jdbc.queryForObject("""
                INSERT INTO rifa (organizador_id, torneo_id, titulo, descripcion, numero_desde, numero_hasta,
                                  precio_numero, venta_desde, venta_hasta, sorteada_en, terminos_aceptados_en,
                                  loteria_declarada_en, pct_gastos_administrativos, estado, creado_por, modificado_por)
                SELECT organizador_id, id, 'Rifa de ' || nombre, 'Una bici', 1, 100, 1000.00,
                       now() - interval '8 days', now() - interval '2 days', now() - interval '1 day',
                       now() - interval '8 days', now() - interval '8 days', 10, ?, 'TEST', 'TEST'
                FROM torneo WHERE id = ?
                RETURNING id""", Long.class, estado, torneo);
        jdbc.update("INSERT INTO premio_rifa (rifa_id, puesto, pct, descripcion) VALUES (?, 1, 100.00, 'Una bici')",
                rifa);
        return rifa;
    }

    /** Las consultas que hace {@code accion}, con la sesión vacía para que nada salga del caché. */
    private long consultas(Runnable accion) {
        entityManager.flush();
        entityManager.clear();
        Statistics estadisticas = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class)
                .getStatistics();
        estadisticas.clear();
        accion.run();
        return estadisticas.getPrepareStatementCount();
    }
}
