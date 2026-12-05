package com.hydra.pica.plataforma_pica.partido.event;

/** Un capitán cargó el resultado (HU-301): el rival lo ve en vivo para aceptarlo u objetarlo. */
public record ResultadoCargado(Long torneoId, Long partidoId) {
}
