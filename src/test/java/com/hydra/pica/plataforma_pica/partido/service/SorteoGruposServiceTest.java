package com.hydra.pica.plataforma_pica.partido.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.control.domain.Auditoria;
import com.hydra.pica.plataforma_pica.control.repository.AuditoriaRepository;
import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.partido.domain.Grupo;
import com.hydra.pica.plataforma_pica.partido.domain.SorteoGrupos;
import com.hydra.pica.plataforma_pica.partido.dto.SorteoGruposDetalle;
import com.hydra.pica.plataforma_pica.partido.repository.GrupoInscripcionRepository;
import com.hydra.pica.plataforma_pica.partido.repository.GrupoRepository;
import com.hydra.pica.plataforma_pica.rifa.service.Drand;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Formato;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * El sorteo de los grupos (CR-02): 8 inscriptos en 2 grupos de 4, con la ronda 1000 de drand fijada al cerrar la
 * inscripción.
 */
@ExtendWith(MockitoExtension.class)
class SorteoGruposServiceTest {

    private static final List<Long> INSCRIPTOS = List.of(101L, 102L, 103L, 104L, 105L, 106L, 107L, 108L);

    @Mock private Drand drand;
    @Mock private InscripcionRepository inscripcionRepository;
    @Mock private GrupoRepository grupoRepository;
    @Mock private GrupoInscripcionRepository grupoInscripcionRepository;
    @Mock private AuditoriaRepository auditoriaRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private ApplicationEventPublisher eventos;
    @Mock private TorneoRepository torneoRepository;

    @InjectMocks private SorteoGruposService sorteoGruposService;

    private Torneo torneo;

    @BeforeEach
    void cerradoConGrupos() {
        torneo = Entidades.torneo(1L, Entidades.usuario(9L, "org"), EstadoTorneo.INSCRIPCION_CERRADA);
        torneo.setFormato(Formato.GRUPOS_Y_ELIMINACION);
        torneo.setCupoMaximo(8);
        torneo.setTamanioGrupo(4);
        torneo.setClasificanPorGrupo(2);
        torneo.setPuntosVictoria(3);
        torneo.setPuntosEmpate(1);
        torneo.setSemillaRonda(1000L);
        torneo.setListaHash("hash-de-la-lista");
        torneo.setCompromisoHash("compromiso");
    }

    @Test
    void hastaQueSalgaLaRondaNoSeSorteaYElConflictoDiceDesdeCuando() {
        Instant sale = Instant.parse("2031-03-08T12:02:00Z");
        when(inscripcionRepository.idsPorTorneoYEstado(1L, EstadoInscripcion.CONFIRMADA)).thenReturn(INSCRIPTOS);
        when(drand.salio(1000L)).thenReturn(false);
        when(drand.salida(1000L)).thenReturn(sale);

        assertThatThrownBy(() -> sorteoGruposService.sortear(torneo, 9L))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.SEMILLA_NO_DISPONIBLE);
                    assertThat(e.getPropiedades()).isEqualTo(Map.of("disponibleEn", sale));
                });
        verifyNoInteractions(auditoriaRepository);
    }

    @Test
    void conLaRondaGuardadaSeSorteaConSuValorYQuedaEnLaAuditoria() {
        AtomicLong ids = new AtomicLong(30);
        when(inscripcionRepository.idsPorTorneoYEstado(1L, EstadoInscripcion.CONFIRMADA)).thenReturn(INSCRIPTOS);
        when(drand.salio(1000L)).thenReturn(true);
        when(drand.pulso(1000L)).thenReturn(new Drand.Pulso(1000L, "valor-de-la-ronda", "firma-de-la-ronda"));
        when(grupoRepository.save(any(Grupo.class))).thenAnswer(invocacion -> {
            Grupo grupo = invocacion.getArgument(0);
            ReflectionTestUtils.setField(grupo, "id", ids.incrementAndGet());
            return grupo;
        });
        when(inscripcionRepository.getReferenceById(anyLong()))
                .thenAnswer(invocacion -> Entidades.inscripcion(invocacion.getArgument(0), torneo, null));

        Map<Grupo, List<Long>> grupos = sorteoGruposService.sortear(torneo, 9L);

        assertThat(grupos.values()).containsExactlyElementsOf(SorteoGrupos.repartir("valor-de-la-ronda", INSCRIPTOS, 2));
        assertThat(grupos.keySet()).extracting(Grupo::getLetra).containsExactly("A", "B");
        assertThat(torneo).extracting(Torneo::getSemillaBracket, Torneo::getSemillaFirma)
                .containsExactly("valor-de-la-ronda", "firma-de-la-ronda");
        ArgumentCaptor<Auditoria> auditoria = ArgumentCaptor.forClass(Auditoria.class);
        verify(auditoriaRepository).save(auditoria.capture());
        assertThat(auditoria.getValue().getDetalle()).containsEntry("grupos", "SORTEADOS")
                .containsEntry("cantidad", 2)
                .containsEntry("semilla", "valor-de-la-ronda")
                .containsEntry("semillaRonda", 1000L)
                .containsEntry("inscriptos", 8);
    }

    @Test
    void antesDelSorteoSeVeElCompromisoSinSemilla() {
        when(torneoRepository.findByIdAndEliminadoEnIsNull(1L)).thenReturn(Optional.of(torneo));
        when(grupoInscripcionRepository.delTorneo(1L)).thenReturn(List.of());
        when(inscripcionRepository.idsPorTorneoYEstado(1L, EstadoInscripcion.CONFIRMADA)).thenReturn(INSCRIPTOS);
        when(drand.url(1000L)).thenReturn("https://drand/public/1000");

        SorteoGruposDetalle sorteo = sorteoGruposService.ver(1L);

        assertThat(sorteo).extracting(SorteoGruposDetalle::compromisoHash, SorteoGruposDetalle::semilla,
                        SorteoGruposDetalle::semillaRonda, SorteoGruposDetalle::cantidadGrupos)
                .containsExactly("compromiso", null, 1000L, 2);
        assertThat(sorteo.inscripciones()).isEqualTo(INSCRIPTOS);
        assertThat(sorteo.grupos()).isEmpty();
    }
}
