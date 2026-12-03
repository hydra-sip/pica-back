package com.hydra.pica.plataforma_pica.torneo.service;

import static com.hydra.pica.plataforma_pica.torneo.service.DatosDePrueba.error;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.partido.repository.PartidoRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.ArbitroDesignado;
import com.hydra.pica.plataforma_pica.torneo.domain.ArbitroDesignadoId;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoDesignacion;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.PermisoArbitro;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.dto.MiDesignacion;
import com.hydra.pica.plataforma_pica.torneo.event.DesignacionRespondida;
import com.hydra.pica.plataforma_pica.torneo.repository.ArbitroDesignadoRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRolRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

/** El árbitro ve sus designaciones y acepta o rechaza las pendientes (HU-807, PICA-313). */
@ExtendWith(MockitoExtension.class)
class DesignacionesServiceTest {

    private static final Long TORNEO_ID = 17L;
    private static final Long ARBITRO_ID = 7L;
    private static final ArbitroDesignadoId ID = new ArbitroDesignadoId(TORNEO_ID, ARBITRO_ID);

    @Mock private ArbitroDesignadoRepository arbitroRepository;
    @Mock private TorneoRepository torneoRepository;
    @Mock private UsuarioRolRepository usuarioRolRepository;
    @Mock private HonorariosService honorariosService;
    @Mock private PartidoRepository partidoRepository;
    @Mock private ApplicationEventPublisher eventos;

    @InjectMocks private DesignacionesService designacionesService;

    private final Usuario arbitro = DatosDePrueba.usuario(ARBITRO_ID, "juez_desig");
    private final Torneo torneo =
            DatosDePrueba.torneo(TORNEO_ID, DatosDePrueba.usuario(1L, "org_desig"), EstadoTorneo.BORRADOR);

    @Test
    void lasPendientesVanPrimero() {
        Torneo otro = DatosDePrueba.torneo(18L, torneo.getOrganizador(), EstadoTorneo.BORRADOR);
        ArbitroDesignado aceptada = new ArbitroDesignado(otro, arbitro, Set.of(PermisoArbitro.CARGAR_RESULTADOS));
        aceptada.aceptar();
        ArbitroDesignado pendiente = new ArbitroDesignado(torneo, arbitro, Set.of(PermisoArbitro.CARGAR_RESULTADOS));
        when(honorariosService.delArbitro(ARBITRO_ID)).thenReturn(Map.of());
        when(arbitroRepository.delArbitro(ARBITRO_ID)).thenReturn(List.of(aceptada, pendiente));

        List<MiDesignacion> mias = designacionesService.mias(ARBITRO_ID);

        assertThat(mias).extracting(MiDesignacion::estado)
                .containsExactly(EstadoDesignacion.PENDIENTE, EstadoDesignacion.ACEPTADO);
    }

    @Test
    void lasObjecionesSoloCuentanDondeAceptoConPermisoParaResolverlas() {
        ArbitroDesignado conPermiso = new ArbitroDesignado(torneo, arbitro, Set.of(PermisoArbitro.RESOLVER_OBJECIONES));
        conPermiso.aceptar();
        ArbitroDesignado sinPermiso = new ArbitroDesignado(DatosDePrueba.torneo(18L, torneo.getOrganizador(),
                EstadoTorneo.EN_CURSO), arbitro, Set.of(PermisoArbitro.CARGAR_RESULTADOS));
        sinPermiso.aceptar();
        ArbitroDesignado sinAceptar = new ArbitroDesignado(DatosDePrueba.torneo(19L, torneo.getOrganizador(),
                EstadoTorneo.EN_CURSO), arbitro, Set.of(PermisoArbitro.RESOLVER_OBJECIONES));
        when(honorariosService.delArbitro(ARBITRO_ID)).thenReturn(Map.of());
        when(arbitroRepository.delArbitro(ARBITRO_ID)).thenReturn(List.of(conPermiso, sinPermiso, sinAceptar));
        when(partidoRepository.objetados(List.of(TORNEO_ID))).thenReturn(List.of(objetados(TORNEO_ID, 2)));

        List<MiDesignacion> mias = designacionesService.mias(ARBITRO_ID);

        assertThat(mias).extracting(MiDesignacion::torneoId, MiDesignacion::objecionesPendientes)
                .containsExactlyInAnyOrder(tuple(TORNEO_ID, 2L), tuple(18L, 0L), tuple(19L, 0L));
    }

    @Test
    void sinNingunaAceptadaConPermisoNoSeBuscanObjeciones() {
        ArbitroDesignado sinPermiso = new ArbitroDesignado(torneo, arbitro, Set.of(PermisoArbitro.CARGAR_RESULTADOS));
        sinPermiso.aceptar();
        when(honorariosService.delArbitro(ARBITRO_ID)).thenReturn(Map.of());
        when(arbitroRepository.delArbitro(ARBITRO_ID)).thenReturn(List.of(sinPermiso));

        List<MiDesignacion> mias = designacionesService.mias(ARBITRO_ID);

        assertThat(mias).singleElement().extracting(MiDesignacion::objecionesPendientes).isEqualTo(0L);
        verifyNoInteractions(partidoRepository);
    }

    @Test
    void sinElCodigoDeImparcialidadNoAcepta() {
        designacion(EstadoDesignacion.PENDIENTE);

        assertThatThrownBy(() -> designacionesService.aceptar(ARBITRO_ID, TORNEO_ID, false))
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.CONFLICT, CodigoError.COMPROMISO_NO_ACEPTADO));
    }

    @Test
    void alAceptarQuedaAceptadaYSePublicaLaRespuesta() {
        ArbitroDesignado designacion = designacion(EstadoDesignacion.PENDIENTE);
        when(usuarioRolRepository.tieneRolActivo(ARBITRO_ID, "ARBITRO")).thenReturn(true);

        MiDesignacion aceptada = designacionesService.aceptar(ARBITRO_ID, TORNEO_ID, true);

        assertThat(aceptada.estado()).isEqualTo(EstadoDesignacion.ACEPTADO);
        assertThat(designacion.getRespondidoEn()).isNotNull();
        verify(arbitroRepository).saveAndFlush(designacion);
        verify(eventos).publishEvent(new DesignacionRespondida(TORNEO_ID, ARBITRO_ID, EstadoDesignacion.ACEPTADO));
    }

    @Test
    void alRechazarQuedaElMotivoSinEspaciosVuelveElHonorarioYSePublicaLaRespuesta() {
        ArbitroDesignado designacion = designacion(EstadoDesignacion.PENDIENTE);

        MiDesignacion rechazada = designacionesService.rechazar(ARBITRO_ID, TORNEO_ID, "  Viajo ese fin de semana ");

        assertThat(rechazada.estado()).isEqualTo(EstadoDesignacion.RECHAZADO);
        assertThat(rechazada.motivoRechazo()).isEqualTo("Viajo ese fin de semana");
        verify(arbitroRepository).saveAndFlush(designacion);
        verify(honorariosService).devolverDelArbitro(torneo, ARBITRO_ID, "el árbitro rechazó la designación");
        verify(eventos).publishEvent(new DesignacionRespondida(TORNEO_ID, ARBITRO_ID, EstadoDesignacion.RECHAZADO));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void elMotivoDelRechazoEsOpcional(String motivo) {
        designacion(EstadoDesignacion.PENDIENTE);

        MiDesignacion rechazada = designacionesService.rechazar(ARBITRO_ID, TORNEO_ID, motivo);

        assertThat(rechazada.motivoRechazo()).isNull();
    }

    @ParameterizedTest
    @EnumSource(value = EstadoDesignacion.class, names = {"ACEPTADO", "RECHAZADO"})
    void unaDesignacionSeRespondeUnaSolaVez(EstadoDesignacion estado) {
        designacion(estado);

        assertThatThrownBy(() -> designacionesService.rechazar(ARBITRO_ID, TORNEO_ID, null))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCodigo()).isEqualTo(CodigoError.DESIGNACION_YA_RESPONDIDA);
                    assertThat(e.getPropiedades()).containsEntry("estado", estado);
                });
    }

    @Test
    void sinDesignacionEnElTorneoEs404() {
        when(torneoRepository.buscarBloqueado(TORNEO_ID)).thenReturn(Optional.of(torneo));
        when(arbitroRepository.findById(ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> designacionesService.aceptar(ARBITRO_ID, TORNEO_ID, true))
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.NOT_FOUND, CodigoError.DESIGNACION_NO_ENCONTRADA));
    }

    @Test
    void sinElTorneoOConElTorneoDadoDeBajaEs404() {
        torneo.setEliminadoEn(Instant.parse("2026-11-01T12:00:00Z"));
        when(torneoRepository.buscarBloqueado(TORNEO_ID)).thenReturn(Optional.of(torneo));

        assertThatThrownBy(() -> designacionesService.rechazar(ARBITRO_ID, TORNEO_ID, null))
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.NOT_FOUND, CodigoError.DESIGNACION_NO_ENCONTRADA));
    }

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = {"FINALIZADO", "CANCELADO", "CANCELACION_EN_REVISION"})
    void conElTorneoTerminadoOEnRevisionNoSeResponde(EstadoTorneo estado) {
        torneo.setEstado(estado);
        designacion(EstadoDesignacion.PENDIENTE);

        assertThatThrownBy(() -> designacionesService.aceptar(ARBITRO_ID, TORNEO_ID, true))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.CONFLICT, CodigoError.TORNEO_NO_EDITABLE));
    }

    /** La designación del árbitro en el torneo, en ese estado, con el torneo bloqueado. */
    private ArbitroDesignado designacion(EstadoDesignacion estado) {
        ArbitroDesignado designacion = new ArbitroDesignado(torneo, arbitro, Set.of(PermisoArbitro.CARGAR_RESULTADOS));
        designacion.setEstado(estado);
        when(torneoRepository.buscarBloqueado(TORNEO_ID)).thenReturn(Optional.of(torneo));
        when(arbitroRepository.findById(ID)).thenReturn(Optional.of(designacion));
        return designacion;
    }

    private static PartidoRepository.ObjetadosDelTorneo objetados(Long torneoId, long cantidad) {
        return new PartidoRepository.ObjetadosDelTorneo() {
            @Override
            public Long getTorneoId() {
                return torneoId;
            }

            @Override
            public long getCantidad() {
                return cantidad;
            }
        };
    }
}
