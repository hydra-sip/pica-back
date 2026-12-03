package com.hydra.pica.plataforma_pica.torneo.service;

import static com.hydra.pica.plataforma_pica.torneo.service.DatosDePrueba.error;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.Set;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.equipo.repository.NominaRepository;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.partido.repository.PartidoRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.ArbitroDesignado;
import com.hydra.pica.plataforma_pica.torneo.domain.ArbitroDesignadoId;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoDesignacion;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.PermisoArbitro;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.dto.ArbitroDetalle;
import com.hydra.pica.plataforma_pica.torneo.dto.DesignarArbitroRequest;
import com.hydra.pica.plataforma_pica.torneo.repository.ArbitroDesignadoRepository;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRolRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

/** El organizador designa y quita árbitros (HU-203, PICA-236). */
@ExtendWith(MockitoExtension.class)
class ArbitrosTorneoServiceTest {

    private static final Long ORGANIZADOR_ID = 1L;
    private static final Long TORNEO_ID = 17L;
    private static final Long ARBITRO_ID = 7L;
    private static final Set<PermisoArbitro> LOS_DOS =
            Set.of(PermisoArbitro.CARGAR_RESULTADOS, PermisoArbitro.RESOLVER_OBJECIONES);

    @Mock private TorneosPropios torneosPropios;
    @Mock private ArbitroDesignadoRepository arbitroRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private UsuarioRolRepository usuarioRolRepository;
    @Mock private InscripcionRepository inscripcionRepository;
    @Mock private NominaRepository nominaRepository;
    @Mock private PartidoRepository partidoRepository;
    @Mock private HonorariosService honorariosService;
    @Mock private ApplicationEventPublisher eventos;

    @InjectMocks private ArbitrosTorneoService arbitrosService;

    private final Usuario arbitro = DatosDePrueba.usuario(ARBITRO_ID, "juez_gomez");
    private final Torneo torneo =
            DatosDePrueba.torneo(TORNEO_ID, DatosDePrueba.usuario(ORGANIZADOR_ID, "org"), EstadoTorneo.BORRADOR);

    @Test
    void unUsuarioInexistenteNoSeDesigna() {
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(usuarioRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> arbitrosService.designar(ORGANIZADOR_ID, TORNEO_ID,
                new DesignarArbitroRequest(999L, LOS_DOS)))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.NOT_FOUND, CodigoError.USUARIO_NO_ENCONTRADO));
    }

    @Test
    void sinElRolDeArbitroNoSeDesigna() {
        arbitro.setEstado(EstadoUsuario.ACTIVO);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(usuarioRepository.findById(ARBITRO_ID)).thenReturn(Optional.of(arbitro));
        when(usuarioRolRepository.tieneRolActivo(ARBITRO_ID, "ARBITRO")).thenReturn(false);

        assertThatThrownBy(() -> designar(LOS_DOS))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.CONFLICT, CodigoError.USUARIO_NO_ES_ARBITRO));
    }

    @ParameterizedTest
    @EnumSource(value = EstadoUsuario.class, names = "ACTIVO", mode = EnumSource.Mode.EXCLUDE)
    void unArbitroQueNoEstaActivoNoSeDesigna(EstadoUsuario estado) {
        arbitro.setEstado(estado);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(usuarioRepository.findById(ARBITRO_ID)).thenReturn(Optional.of(arbitro));

        assertThatThrownBy(() -> designar(LOS_DOS))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.CONFLICT, CodigoError.USUARIO_NO_ES_ARBITRO));
    }

    @Test
    void enUnTorneoConDineroNoSeDesignaAQuienNoVerificoSuIdentidad() {
        torneo.setValorInscripcion(new BigDecimal("1000"));
        activo();
        when(arbitroRepository.findById(new ArbitroDesignadoId(TORNEO_ID, ARBITRO_ID))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> designar(LOS_DOS))
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.CONFLICT, CodigoError.IDENTIDAD_NO_VERIFICADA));
    }

    @ParameterizedTest
    @EnumSource(value = EstadoDesignacion.class, names = {"PENDIENTE", "ACEPTADO"})
    void elMismoArbitroNoSeDesignaDosVeces(EstadoDesignacion estado) {
        ArbitroDesignado previo = new ArbitroDesignado(torneo, arbitro, LOS_DOS);
        previo.setEstado(estado);
        activo();
        when(arbitroRepository.findById(new ArbitroDesignadoId(TORNEO_ID, ARBITRO_ID))).thenReturn(Optional.of(previo));

        assertThatThrownBy(() -> designar(LOS_DOS))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.CONFLICT, CodigoError.ARBITRO_DUPLICADO));
    }

    @Test
    void aQuienRechazoSeLoPuedeVolverADesignarConLosPermisosNuevos() {
        ArbitroDesignado previo = new ArbitroDesignado(torneo, arbitro, Set.of(PermisoArbitro.RESOLVER_OBJECIONES));
        previo.rechazar("No puedo");
        activo();
        when(arbitroRepository.findById(new ArbitroDesignadoId(TORNEO_ID, ARBITRO_ID))).thenReturn(Optional.of(previo));
        when(arbitroRepository.saveAndFlush(any(ArbitroDesignado.class))).thenAnswer(i -> i.getArgument(0));

        ArbitroDetalle otraVez = designar(LOS_DOS);

        assertThat(otraVez.estado()).isEqualTo(EstadoDesignacion.PENDIENTE);
        assertThat(otraVez.motivoRechazo()).isNull();
        assertThat(otraVez.respondidoEn()).isNull();
        assertThat(otraVez.permisos()).containsExactlyInAnyOrderElementsOf(LOS_DOS);
    }

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = {"FINALIZADO", "CANCELADO", "CANCELACION_EN_REVISION"})
    void conElTorneoTerminadoOEnRevisionNoSeCambianLosArbitros(EstadoTorneo estado) {
        torneo.setEstado(estado);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);

        assertThatThrownBy(() -> designar(LOS_DOS))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.CONFLICT, CodigoError.TORNEO_NO_EDITABLE));
    }

    @Test
    void siElOrganizadorQuitaAlArbitroElHonorarioVuelve() {
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(arbitroRepository.findById(new ArbitroDesignadoId(TORNEO_ID, ARBITRO_ID)))
                .thenReturn(Optional.of(new ArbitroDesignado(torneo, arbitro, LOS_DOS)));

        arbitrosService.quitar(ORGANIZADOR_ID, TORNEO_ID, ARBITRO_ID);

        verify(honorariosService).devolverDelArbitro(torneo, ARBITRO_ID, "el organizador lo quitó del torneo");
    }

    private ArbitroDetalle designar(Set<PermisoArbitro> permisos) {
        return arbitrosService.designar(ORGANIZADOR_ID, TORNEO_ID, new DesignarArbitroRequest(ARBITRO_ID, permisos));
    }

    /** Un árbitro activo con el rol, en un torneo propio y sin terminar. */
    private void activo() {
        arbitro.setEstado(EstadoUsuario.ACTIVO);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(usuarioRepository.findById(ARBITRO_ID)).thenReturn(Optional.of(arbitro));
        when(usuarioRolRepository.tieneRolActivo(ARBITRO_ID, "ARBITRO")).thenReturn(true);
    }
}
