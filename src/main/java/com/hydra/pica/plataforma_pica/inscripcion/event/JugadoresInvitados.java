package com.hydra.pica.plataforma_pica.inscripcion.event;

import java.util.List;

/**
 * El capitán sumó jugadores a la nómina de un borrador ({@code reemplazo} falso) o le propuso a uno entrar en lugar
 * de otro en una inscripción confirmada ({@code reemplazo} verdadero). Cada uno tiene que aceptar o rechazar.
 */
public record JugadoresInvitados(Long inscripcionId, List<Long> usuarioIds, boolean reemplazo) {
}
