package com.hydra.pica.plataforma_pica.inscripcion.event;

/** Un invitado aceptó o rechazó su lugar en la nómina o el reemplazo que le propuso el capitán. */
public record InvitacionRespondida(Long inscripcionId, Long usuarioId, boolean aceptada, boolean reemplazo) {
}
