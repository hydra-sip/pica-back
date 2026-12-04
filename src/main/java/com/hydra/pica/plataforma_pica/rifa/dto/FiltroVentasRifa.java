package com.hydra.pica.plataforma_pica.rifa.dto;

import java.time.LocalDate;

import com.hydra.pica.plataforma_pica.rifa.domain.EstadoNumero;
import org.springframework.format.annotation.DateTimeFormat;

/**
 * Los filtros del listado de ventas de rifas; uno en null no filtra. Los textos buscan cada palabra sin importar
 * tildes ni mayúsculas.
 *
 * @param rifa        en el título de la rifa
 * @param organizador en el nombre, apellido o usuario del organizador
 * @param comprador   en el nombre, apellido, usuario o número de documento del comprador
 * @param estado      VENDIDO o REINTEGRADO; sin él, los dos
 * @param desde       día de compra, en hora de Argentina, inclusive
 * @param hasta       día de compra, en hora de Argentina, inclusive
 */
public record FiltroVentasRifa(
        Long rifaId,
        String rifa,
        String organizador,
        String comprador,
        EstadoNumero estado,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta) {

    /** Todas las ventas de una rifa: el reporte del organizador. */
    public static FiltroVentasRifa deLaRifa(Long rifaId) {
        return new FiltroVentasRifa(rifaId, null, null, null, null, null, null);
    }
}
