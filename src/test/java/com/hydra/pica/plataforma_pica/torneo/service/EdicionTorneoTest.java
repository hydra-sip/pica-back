package com.hydra.pica.plataforma_pica.torneo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Qué se puede cambiar de un torneo según su estado y sus inscripciones (HU-202, PICA-206). */
@ExtendWith(MockitoExtension.class)
class EdicionTorneoTest {

    private static final Long TORNEO_ID = 17L;

    @Mock private InscripcionRepository inscripcionRepository;

    @InjectMocks private EdicionTorneo edicionTorneo;

    @Test
    void enBorradorNoHayNadaBloqueado() {
        Torneo torneo = torneo(EstadoTorneo.BORRADOR);

        assertThat(edicionTorneo.bloqueados(torneo)).isEmpty();
        assertThat(EdicionTorneo.editable(EstadoTorneo.BORRADOR)).isTrue();
    }

    @Test
    void conLaInscripcionAbiertaYSinPagasQuedaSelladoLoQuePidioLaPublicacion() {
        when(inscripcionRepository.countByTorneoIdAndEstado(TORNEO_ID, EstadoInscripcion.CONFIRMADA)).thenReturn(0L);

        assertThat(edicionTorneo.bloqueados(torneo(EstadoTorneo.INSCRIPCION_ABIERTA)))
                .containsExactly("disciplina", "formato", "reglasGrupos", "tipoParticipante", "reglamentoTexto");
    }

    @Test
    void conLaInscripcionCerradaTampocoSeCambianElCierreNiElCupoMaximo() {
        when(inscripcionRepository.countByTorneoIdAndEstado(TORNEO_ID, EstadoInscripcion.CONFIRMADA)).thenReturn(0L);

        assertThat(edicionTorneo.bloqueados(torneo(EstadoTorneo.INSCRIPCION_CERRADA)))
                .containsExactly("disciplina", "formato", "reglasGrupos", "tipoParticipante", "cierreInscripcionEn",
                        "reglamentoTexto", "cupoMaximo");
    }

    @Test
    void conUnaInscripcionPagaSoloQuedanElNombreLaDescripcionYElCupoMaximo() {
        when(inscripcionRepository.countByTorneoIdAndEstado(TORNEO_ID, EstadoInscripcion.CONFIRMADA)).thenReturn(1L);

        assertThat(edicionTorneo.bloqueados(torneo(EstadoTorneo.INSCRIPCION_ABIERTA)))
                .containsExactly("disciplina", "formato", "reglasGrupos", "modalidad", "tipoParticipante", "sede",
                        "canchas", "fechaInicio", "fechaFin", "cierreInscripcionEn", "reglamentoTexto",
                        "cupoMinimo", "tamanioEquipo", "nominaMaxima");
    }

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = {"EN_CURSO", "FINALIZADO", "CANCELACION_EN_REVISION", "CANCELADO"})
    void empezadoOTerminadoNoSeModificaNada(EstadoTorneo estado) {
        Torneo torneo = torneo(estado);

        assertThat(EdicionTorneo.editable(estado)).isFalse();
        assertThat(edicionTorneo.bloqueados(torneo)).containsExactlyElementsOf(EdicionTorneo.CAMPOS);
        verifyNoInteractions(inscripcionRepository);
    }

    @Test
    void ocupanCupoLasPendientesDePagoYLasConfirmadas() {
        when(inscripcionRepository.countByTorneoIdAndEstado(TORNEO_ID, EstadoInscripcion.PENDIENTE_PAGO)).thenReturn(1L);
        when(inscripcionRepository.countByTorneoIdAndEstado(TORNEO_ID, EstadoInscripcion.CONFIRMADA)).thenReturn(2L);

        assertThat(edicionTorneo.inscriptos(TORNEO_ID)).isEqualTo(3);
    }

    private static Torneo torneo(EstadoTorneo estado) {
        return DatosDePrueba.torneo(TORNEO_ID, null, estado);
    }
}
