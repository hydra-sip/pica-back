package com.hydra.pica.plataforma_pica.inscripcion.dto;

import java.time.Instant;

import com.hydra.pica.plataforma_pica.inscripcion.domain.Reemplazo;
import com.hydra.pica.plataforma_pica.user.dto.UsuarioPublico;

public record ReemplazoDetalle(
        UsuarioPublico sale,
        UsuarioPublico entra,
        Instant reemplazadoEn,
        UsuarioPublico realizadoPor,
        boolean pendiente) {

    public static ReemplazoDetalle de(Reemplazo reemplazo) {
        return new ReemplazoDetalle(
                UsuarioPublico.desde(reemplazo.getSale()),
                UsuarioPublico.desde(reemplazo.getEntra()),
                // el cambio se hace cuando el que entra acepta; mientras está pendiente, cuándo se propuso
                reemplazo.estaPendiente() ? reemplazo.getCreadoEn() : reemplazo.getAceptadoEn(),
                UsuarioPublico.desde(reemplazo.getRealizadoPor()),
                reemplazo.estaPendiente());
    }
}
