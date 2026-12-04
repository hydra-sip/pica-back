package com.hydra.pica.plataforma_pica.rifa.controller;

import com.hydra.pica.plataforma_pica.common.archivo.FormatoArchivo;
import com.hydra.pica.plataforma_pica.common.dto.PaginaResponse;
import com.hydra.pica.plataforma_pica.rifa.dto.FiltroVentasRifa;
import com.hydra.pica.plataforma_pica.rifa.dto.VentaRifa;
import com.hydra.pica.plataforma_pica.rifa.service.ArchivoVentasRifa;
import com.hydra.pica.plataforma_pica.rifa.service.VentasRifaService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Las ventas de todas las rifas en el backoffice: el listado con sus filtros y el mismo listado para descargar en CSV
 * o PDF. Los filtros son los de {@link FiltroVentasRifa}.
 */
@RestController
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('RIFA_ADMINISTRAR')")
@RequestMapping("/api/v1/admin/rifas/ventas")
public class AdminVentaRifaController {

    private final VentasRifaService ventasRifaService;

    @GetMapping
    public PaginaResponse<VentaRifa> listar(@ModelAttribute FiltroVentasRifa filtro,
            @RequestParam(required = false, defaultValue = "0") @Min(0) int page,
            @RequestParam(required = false, defaultValue = "20") @Min(1) @Max(100) int size) {
        return PaginaResponse.desde(ventasRifaService.listar(filtro, PageRequest.of(page, size)));
    }

    @GetMapping("/archivo")
    public ResponseEntity<byte[]> descargar(@ModelAttribute FiltroVentasRifa filtro, @RequestParam String formato) {
        FormatoArchivo pedido = FormatoArchivo.de(formato);
        return pedido.adjunto("ventas-rifas",
                ArchivoVentasRifa.delBackoffice(ventasRifaService.todas(filtro), pedido));
    }
}
