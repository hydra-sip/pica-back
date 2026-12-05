package com.hydra.pica.plataforma_pica.inscripcion.event;

/** Se pagó una inscripción y quedó confirmada: el pozo del torneo creció (PICA-543). */
public record InscripcionPagada(Long torneoId, Long inscripcionId) {
}
