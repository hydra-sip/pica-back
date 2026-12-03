package com.hydra.pica.plataforma_pica.inscripcion.service;

import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.AHORA;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.ORGANIZADOR_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.TORNEO_ID;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.deEquipo;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.equipo;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.individual;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.torneo;
import static com.hydra.pica.plataforma_pica.inscripcion.service.Entidades.usuario;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;

import com.hydra.pica.plataforma_pica.control.domain.AccionAuditoria;
import com.hydra.pica.plataforma_pica.control.domain.Auditoria;
import com.hydra.pica.plataforma_pica.control.repository.AuditoriaRepository;
import com.hydra.pica.plataforma_pica.equipo.domain.Nomina;
import com.hydra.pica.plataforma_pica.equipo.repository.NominaRepository;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.MotivoCierre;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.rifa.service.Drand;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.TipoParticipante;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Lo que deja el cierre de la inscripción en un torneo sin grupos: las que no llegaron a pagar se cancelan, la lista de
 * confirmadas queda sellada y el cierre se audita. La ronda del sorteo de grupos está en {@link CierreInscripcionRondaTest}.
 */
@ExtendWith(MockitoExtension.class)
class CierreInscripcionTest {

    private static final List<EstadoInscripcion> EN_CURSO = List.of(EstadoInscripcion.BORRADOR, EstadoInscripcion.PENDIENTE_PAGO);
    private static final List<EstadoInscripcion> CONFIRMADAS = List.of(EstadoInscripcion.CONFIRMADA);

    @Mock private InscripcionRepository inscripcionRepository;
    @Mock private NominaRepository nominaRepository;
    @Mock private AuditoriaRepository auditoriaRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private Drand drand;

    private CierreInscripcion cierre;
    private final Torneo torneo = torneo(TipoParticipante.INDIVIDUAL);

    @BeforeEach
    void armar() {
        cierre = new CierreInscripcion(inscripcionRepository, nominaRepository, auditoriaRepository, usuarioRepository,
                torneoRepository, drand, Clock.fixed(AHORA, ZoneOffset.UTC));
    }

    @Test
    void alCerrarSeCancelanLosBorradoresYLasPendientesDePago() {
        Inscripcion borrador = individual(21, torneo, usuario(4), EstadoInscripcion.BORRADOR);
        Inscripcion pendiente = individual(22, torneo, usuario(5), EstadoInscripcion.PENDIENTE_PAGO);
        conInscripciones(List.of(borrador, pendiente), List.of());

        cierre.cerrar(torneo, MotivoCierre.FECHA, null);

        assertThat(List.of(borrador, pendiente)).extracting(Inscripcion::getEstado).containsOnly(EstadoInscripcion.CANCELADA);
        assertThat(torneo.getEstado()).isEqualTo(EstadoTorneo.INSCRIPCION_CERRADA);
        assertThat(torneo.getListaSelladaEn()).isEqualTo(AHORA);
        assertThat(auditoriaGuardada().getDetalle()).containsEntry("canceladas", 2);
        verify(torneoRepository).saveAndFlush(torneo);
    }

    @Test
    void laListaSelladaLlevaLaLineaDeCadaInscripcionIndividual() {
        conInscripciones(List.of(), List.of(individual(20, torneo, usuario(2), EstadoInscripcion.CONFIRMADA)));

        cierre.cerrar(torneo, MotivoCierre.CUPO, null);

        // sha256 de «20;U;2»
        assertThat(torneo.getListaHash()).isEqualTo("473bb788bfdb8eecfe6aadc1d9deb9d030a582911dc716de76789e640eaa0428");
    }

    @Test
    void unEquipoSinRepartoSellaSuNominaDeMenorAMayor() {
        conInscripciones(List.of(), List.of(deEquipo(21, torneo, equipo(30, usuario(3)), EstadoInscripcion.CONFIRMADA)));
        when(nominaRepository.findAllByIdInscripcionId(21L))
                .thenReturn(List.of(new Nomina(5L, 30L, 21L), new Nomina(3L, 30L, 21L)));

        cierre.cerrar(torneo, MotivoCierre.CUPO, null);

        // sha256 de «21;E;30;3,5»
        assertThat(torneo.getListaHash()).isEqualTo("343da700672ce38ee1824360bfe3339de1b341a6cd09ce30aedd42c4f7075f54");
    }

    @Test
    void unEquipoConRepartoSellaElPorcentajeDeCadaIntegrante() {
        conInscripciones(List.of(), List.of(deEquipo(22, torneo, equipo(30, usuario(3)), EstadoInscripcion.CONFIRMADA)));
        when(nominaRepository.findAllByIdInscripcionId(22L)).thenReturn(List.of(
                new Nomina(5L, 30L, 22L, new BigDecimal("40.00")), new Nomina(3L, 30L, 22L, new BigDecimal("60.00"))));

        cierre.cerrar(torneo, MotivoCierre.CUPO, null);

        // sha256 de «22;E;30;3:60.00,5:40.00»
        assertThat(torneo.getListaHash()).isEqualTo("b5c3a7a08b82ddab5e67db15cebb05084487c3bdc9bd5827885c9e1500c48538");
    }

    @Test
    void elCierreAutomaticoSeAuditaSinActorYSinCompromisoDeSorteo() {
        conInscripciones(List.of(), List.of());

        cierre.cerrar(torneo, MotivoCierre.CUPO, null);

        Auditoria auditoria = auditoriaGuardada();
        assertThat(auditoria.getUsuario()).isNull();
        assertThat(auditoria.getAccion()).isEqualTo(AccionAuditoria.CIERRE_INSCRIPCION);
        assertThat(auditoria.getEntidad()).isEqualTo("TORNEO");
        assertThat(auditoria.getEntidadId()).isEqualTo("7");
        // sin confirmadas, el sello es el sha256 del texto vacío
        assertThat(auditoria.getDetalle()).containsOnlyKeys("motivo", "canceladas", "listaHash")
                .containsEntry("motivo", "CUPO")
                .containsEntry("canceladas", 0)
                .containsEntry("listaHash", "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
    }

    @Test
    void elCierreAManoQuedaAuditadoConQuienLoCerro() {
        conInscripciones(List.of(), List.of());
        Usuario organizador = torneo.getOrganizador();
        when(usuarioRepository.getReferenceById(ORGANIZADOR_ID)).thenReturn(organizador);

        cierre.cerrar(torneo, MotivoCierre.MANUAL, ORGANIZADOR_ID);

        Auditoria auditoria = auditoriaGuardada();
        assertThat(auditoria.getUsuario()).isSameAs(organizador);
        assertThat(auditoria.getDetalle()).containsEntry("motivo", "MANUAL").containsEntry("canceladas", 0);
    }

    // --- escenario ------------------------------------------------------------

    private void conInscripciones(List<Inscripcion> enCurso, List<Inscripcion> confirmadas) {
        when(inscripcionRepository.findByTorneoIdAndEstadoInOrderByIdAsc(TORNEO_ID, EN_CURSO)).thenReturn(enCurso);
        when(inscripcionRepository.findByTorneoIdAndEstadoInOrderByIdAsc(TORNEO_ID, CONFIRMADAS)).thenReturn(confirmadas);
    }

    private Auditoria auditoriaGuardada() {
        ArgumentCaptor<Auditoria> auditoria = ArgumentCaptor.forClass(Auditoria.class);
        verify(auditoriaRepository).save(auditoria.capture());
        return auditoria.getValue();
    }
}
