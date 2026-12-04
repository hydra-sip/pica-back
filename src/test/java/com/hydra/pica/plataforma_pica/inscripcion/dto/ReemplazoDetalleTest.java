package com.hydra.pica.plataforma_pica.inscripcion.dto;

import static com.hydra.pica.plataforma_pica.inscripcion.dto.Entidades.deEquipo;
import static com.hydra.pica.plataforma_pica.inscripcion.dto.Entidades.torneo;
import static com.hydra.pica.plataforma_pica.inscripcion.dto.Entidades.usuario;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import com.hydra.pica.plataforma_pica.inscripcion.domain.EstadoInscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.domain.Reemplazo;
import com.hydra.pica.plataforma_pica.user.dto.UsuarioPublico;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class ReemplazoDetalleTest {

    @Test
    void elReemplazoDiceQuienSalioQuienEntroCuandoYQuienLoHizo() {
        Inscripcion inscripcion = deEquipo(torneo(), EstadoInscripcion.CONFIRMADA);
        Reemplazo reemplazo = new Reemplazo(inscripcion, inscripcion.getEquipo(), usuario(2), usuario(4),
                inscripcion.getEquipo().getCapitan());
        Instant cuando = Instant.parse("2026-11-30T18:00:00Z");
        ReflectionTestUtils.setField(reemplazo, "creadoEn", cuando.minusSeconds(60));
        reemplazo.setAceptadoEn(cuando);

        ReemplazoDetalle detalle = ReemplazoDetalle.de(reemplazo);

        assertThat(detalle).isEqualTo(new ReemplazoDetalle(
                new UsuarioPublico(2L, "usuario2", "Nombre2", "Apellido2"),
                new UsuarioPublico(4L, "usuario4", "Nombre4", "Apellido4"),
                cuando,
                new UsuarioPublico(3L, "usuario3", "Nombre3", "Apellido3"), false));
    }
}
