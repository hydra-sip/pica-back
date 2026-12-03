package com.hydra.pica.plataforma_pica.torneo.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

/** La designación de un árbitro y su respuesta (HU-203, HU-807). */
class ArbitroDesignadoTest {

    @ParameterizedTest
    @EnumSource(PermisoArbitro.class)
    void alDesignarloQuedaPendienteConElPermisoQueLeDieron(PermisoArbitro permiso) {
        ArbitroDesignado designado = new ArbitroDesignado(torneo(), arbitro(), Set.of(permiso));

        assertThat(designado.getEstado()).isEqualTo(EstadoDesignacion.PENDIENTE);
        assertThat(designado.getPermisos()).containsExactly(permiso);
        assertThat(designado.getId()).isEqualTo(new ArbitroDesignadoId(17L, 7L));
        assertThat(designado.getRespondidoEn()).isNull();
    }

    @Test
    void conLosDosPermisosCargaResultadosYResuelveObjeciones() {
        ArbitroDesignado designado = new ArbitroDesignado(torneo(), arbitro(),
                Set.of(PermisoArbitro.CARGAR_RESULTADOS, PermisoArbitro.RESOLVER_OBJECIONES));

        assertThat(designado.isCargaResultados()).isTrue();
        assertThat(designado.isResuelveObjeciones()).isTrue();
    }

    @Test
    void alAceptarQuedaAceptadoConLaFechaDeRespuesta() {
        ArbitroDesignado designado = new ArbitroDesignado(torneo(), arbitro(), Set.of(PermisoArbitro.CARGAR_RESULTADOS));

        designado.aceptar();

        assertThat(designado.getEstado()).isEqualTo(EstadoDesignacion.ACEPTADO);
        assertThat(designado.getRespondidoEn()).isNotNull();
        assertThat(designado.getMotivoRechazo()).isNull();
    }

    @Test
    void alRechazarQuedanElMotivoYLaFechaDeRespuesta() {
        ArbitroDesignado designado = new ArbitroDesignado(torneo(), arbitro(), Set.of(PermisoArbitro.CARGAR_RESULTADOS));

        designado.rechazar("Viajo ese fin de semana");

        assertThat(designado.getEstado()).isEqualTo(EstadoDesignacion.RECHAZADO);
        assertThat(designado.getMotivoRechazo()).isEqualTo("Viajo ese fin de semana");
        assertThat(designado.getRespondidoEn()).isNotNull();
    }

    @Test
    void volverADesignarAQuienRechazoLoDejaPendienteConLosPermisosNuevos() {
        ArbitroDesignado designado = new ArbitroDesignado(torneo(), arbitro(),
                Set.of(PermisoArbitro.RESOLVER_OBJECIONES));
        designado.rechazar("No puedo");

        designado.volverADesignar(Set.of(PermisoArbitro.CARGAR_RESULTADOS, PermisoArbitro.RESOLVER_OBJECIONES));

        assertThat(designado.getEstado()).isEqualTo(EstadoDesignacion.PENDIENTE);
        assertThat(designado.getMotivoRechazo()).isNull();
        assertThat(designado.getRespondidoEn()).isNull();
        assertThat(designado.getPermisos())
                .containsExactly(PermisoArbitro.CARGAR_RESULTADOS, PermisoArbitro.RESOLVER_OBJECIONES);
    }

    private static Torneo torneo() {
        Torneo torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", 17L);
        return torneo;
    }

    private static Usuario arbitro() {
        Usuario usuario = new Usuario();
        ReflectionTestUtils.setField(usuario, "id", 7L);
        return usuario;
    }
}
