package com.hydra.pica.plataforma_pica.billetera.controller;

import java.util.List;

import com.hydra.pica.plataforma_pica.billetera.dto.IngresoInscripcion;
import com.hydra.pica.plataforma_pica.billetera.dto.PanelFinanciero;
import com.hydra.pica.plataforma_pica.billetera.service.ArchivoLiquidacion;
import com.hydra.pica.plataforma_pica.billetera.service.PanelFinancieroService;
import com.hydra.pica.plataforma_pica.billetera.service.PanelFinancieroService.LiquidacionFinal;
import com.hydra.pica.plataforma_pica.common.archivo.FormatoArchivo;
import com.hydra.pica.plataforma_pica.common.security.UsuarioActual;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * El panel financiero del torneo y la liquidación final para descargar (HU-608, PICA-342). Sin {@code formato},
 * GET /torneos/{id}/liquidacion sigue siendo el reparto en JSON de {@link CustodiaController}.
 */
@RestController
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
@RequestMapping("/api/v1/torneos/{id}")
public class PanelFinancieroController {

    private final PanelFinancieroService panelFinancieroService;

    @GetMapping("/panel-financiero")
    public PanelFinanciero panel(@PathVariable Long id, @UsuarioActual Long usuarioId) {
        return panelFinancieroService.delTorneo(usuarioId, id);
    }

    /** El libro de ingresos: cada pago de inscripción, el más nuevo primero. */
    @GetMapping("/ingresos")
    public List<IngresoInscripcion> ingresos(@PathVariable Long id, @UsuarioActual Long usuarioId) {
        return panelFinancieroService.ingresos(usuarioId, id);
    }

    @GetMapping(value = "/liquidacion", params = "formato")
    public ResponseEntity<byte[]> descargar(@PathVariable Long id, @RequestParam String formato,
            @UsuarioActual Long usuarioId) {
        FormatoArchivo pedido = FormatoArchivo.de(formato);
        LiquidacionFinal liquidacion = panelFinancieroService.liquidacionFinal(usuarioId, id);
        return pedido.adjunto("liquidacion-torneo-" + id, pedido == FormatoArchivo.PDF
                ? ArchivoLiquidacion.pdf(liquidacion) : ArchivoLiquidacion.csv(liquidacion));
    }
}
