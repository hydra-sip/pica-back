package com.hydra.pica.plataforma_pica.rifa.service;

import java.util.Comparator;
import java.util.List;

import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.NoEncontradoException;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.dto.FiltroVentasRifa;
import com.hydra.pica.plataforma_pica.rifa.dto.VentaRifa;
import com.hydra.pica.plataforma_pica.rifa.repository.NumeroRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.VentaRifaSpecifications;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Los números vendidos de las rifas con su comprador: el listado del backoffice, que filtra entre todas, y el reporte
 * de una rifa para su organizador.
 */
@Service
@RequiredArgsConstructor
public class VentasRifaService {

    private final NumeroRepository numeroRepository;
    private final RifaRepository rifaRepository;

    @Transactional(readOnly = true)
    public Page<VentaRifa> listar(FiltroVentasRifa filtro, Pageable pageable) {
        return numeroRepository.findAll(VentaRifaSpecifications.de(filtro), pageable).map(VentaRifa::de);
    }

    /** Todas las que cumplen el filtro, sin paginar: lo que se descarga. */
    @Transactional(readOnly = true)
    public List<VentaRifa> todas(FiltroVentasRifa filtro) {
        return numeroRepository.findAll(VentaRifaSpecifications.de(filtro)).stream().map(VentaRifa::de).toList();
    }

    /** Las ventas de una rifa del organizador, por número; la de otro no existe (404). */
    @Transactional(readOnly = true)
    public VentasDeLaRifa deLaRifa(Long organizadorId, Long rifaId) {
        Rifa rifa = rifaRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(rifaId, organizadorId)
                .orElseThrow(() -> new NoEncontradoException(CodigoError.RIFA_NO_ENCONTRADA,
                        "No existe la rifa " + rifaId));
        List<VentaRifa> ventas = todas(FiltroVentasRifa.deLaRifa(rifaId)).stream()
                .sorted(Comparator.comparingInt(VentaRifa::numero))
                .toList();
        return new VentasDeLaRifa(rifa.getTitulo(), ventas);
    }

    public record VentasDeLaRifa(String titulo, List<VentaRifa> ventas) {
    }
}
