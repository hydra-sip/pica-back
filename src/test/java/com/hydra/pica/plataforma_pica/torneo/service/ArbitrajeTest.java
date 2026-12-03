package com.hydra.pica.plataforma_pica.torneo.service;

import static com.hydra.pica.plataforma_pica.torneo.service.DatosDePrueba.error;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.Set;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.torneo.domain.ArbitroDesignado;
import com.hydra.pica.plataforma_pica.torneo.domain.ArbitroDesignadoId;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoDesignacion;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.PermisoArbitro;
import com.hydra.pica.plataforma_pica.torneo.repository.ArbitroDesignadoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

/** Quién arbitra (PICA-237): un designado que aceptó, y solo con los permisos que le dieron. */
@ExtendWith(MockitoExtension.class)
class ArbitrajeTest {

    private static final Long TORNEO_ID = 17L;
    private static final Long ARBITRO_ID = 7L;
    private static final ArbitroDesignadoId ID = new ArbitroDesignadoId(TORNEO_ID, ARBITRO_ID);

    @Mock private ArbitroDesignadoRepository arbitroRepository;

    @InjectMocks private Arbitraje arbitraje;

    @Test
    void aceptadoArbitraConElPermisoQueLeDieron() {
        designado(EstadoDesignacion.ACEPTADO, PermisoArbitro.CARGAR_RESULTADOS);

        assertThat(arbitraje.puedeArbitrar(TORNEO_ID, ARBITRO_ID, PermisoArbitro.CARGAR_RESULTADOS)).isTrue();
    }

    @Test
    void aceptadoNoArbitraConUnPermisoQueNoLeDieron() {
        designado(EstadoDesignacion.ACEPTADO, PermisoArbitro.CARGAR_RESULTADOS);

        assertThat(arbitraje.puedeArbitrar(TORNEO_ID, ARBITRO_ID, PermisoArbitro.RESOLVER_OBJECIONES)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = EstadoDesignacion.class, names = "ACEPTADO", mode = EnumSource.Mode.EXCLUDE)
    void sinAceptarNoArbitraAunqueTengaElPermiso(EstadoDesignacion estado) {
        designado(estado, PermisoArbitro.CARGAR_RESULTADOS);

        assertThat(arbitraje.puedeArbitrar(TORNEO_ID, ARBITRO_ID, PermisoArbitro.CARGAR_RESULTADOS)).isFalse();
    }

    @Test
    void quienNoEstaDesignadoOYaLoQuitaronNoArbitra() {
        when(arbitroRepository.findById(ID)).thenReturn(Optional.empty());

        assertThat(arbitraje.puedeArbitrar(TORNEO_ID, ARBITRO_ID, PermisoArbitro.CARGAR_RESULTADOS)).isFalse();
    }

    @Test
    void aceptadoConCualquierPermisoEsArbitroAceptado() {
        designado(EstadoDesignacion.ACEPTADO, PermisoArbitro.RESOLVER_OBJECIONES);

        assertThat(arbitraje.esArbitroAceptado(TORNEO_ID, ARBITRO_ID)).isTrue();
    }

    @Test
    void pendienteNoEsArbitroAceptado() {
        designado(EstadoDesignacion.PENDIENTE, PermisoArbitro.RESOLVER_OBJECIONES);

        assertThat(arbitraje.esArbitroAceptado(TORNEO_ID, ARBITRO_ID)).isFalse();
    }

    @Test
    void exigirSinElPermisoEs403SinPermiso() {
        designado(EstadoDesignacion.ACEPTADO, PermisoArbitro.CARGAR_RESULTADOS);

        assertThatThrownBy(() -> arbitraje.exigir(TORNEO_ID, ARBITRO_ID, PermisoArbitro.RESOLVER_OBJECIONES))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.FORBIDDEN, CodigoError.SIN_PERMISO));
    }

    @Test
    void pendienteTodaviaNoArbitraUnPartido() {
        designado(EstadoDesignacion.PENDIENTE, PermisoArbitro.CARGAR_RESULTADOS);

        assertThatThrownBy(() -> arbitraje.validarArbitroDePartido(TORNEO_ID, ARBITRO_ID))
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.CONFLICT, CodigoError.ARBITRO_NO_HABILITADO));
    }

    @Test
    void quienNoEstaDesignadoNoArbitraUnPartido() {
        when(arbitroRepository.findById(ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> arbitraje.validarArbitroDePartido(TORNEO_ID, ARBITRO_ID))
                .isInstanceOfSatisfying(ApiException.class,
                        error(HttpStatus.CONFLICT, CodigoError.ARBITRO_NO_HABILITADO));
    }

    private void designado(EstadoDesignacion estado, PermisoArbitro permiso) {
        ArbitroDesignado designado = new ArbitroDesignado(
                DatosDePrueba.torneo(TORNEO_ID, null, EstadoTorneo.BORRADOR),
                DatosDePrueba.usuario(ARBITRO_ID, "juez"), Set.of(permiso));
        designado.setEstado(estado);
        when(arbitroRepository.findById(ID)).thenReturn(Optional.of(designado));
    }
}
