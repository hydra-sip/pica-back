package com.hydra.pica.plataforma_pica.rifa.event;

import java.util.List;

import com.hydra.pica.plataforma_pica.rifa.domain.EstadoRifa;

/**
 * Alguien reservó números de la rifa o canceló su reserva (PICA-553): quien mira la grilla la ve cambiar sin recargar.
 * No dice quién fue.
 *
 * @param numeros los que quedaron reservados; vacío al cancelar
 * @param cancelada si se liberó la reserva en vez de tomar números
 */
public record ReservaRifaCambiada(Long rifaId, Long torneoId, EstadoRifa estado, List<Integer> numeros,
                                  boolean cancelada) {
}
