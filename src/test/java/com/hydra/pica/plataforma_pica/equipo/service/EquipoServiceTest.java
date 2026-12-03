package com.hydra.pica.plataforma_pica.equipo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import com.hydra.pica.plataforma_pica.equipo.domain.Equipo;
import com.hydra.pica.plataforma_pica.equipo.dto.EquipoResumen;
import com.hydra.pica.plataforma_pica.equipo.repository.EquipoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.test.util.ReflectionTestUtils;

/** Mis equipos con el repositorio mockeado: el orden lo pone el servicio. El filtro y el paginado, en la integración. */
@ExtendWith(MockitoExtension.class)
class EquipoServiceTest {

    private static final Long CAPITAN_ID = 3L;

    @Mock private EquipoRepository equipoRepository;

    @InjectMocks private EquipoService equipoService;

    @Test
    void elOrdenDelClienteSeIgnora() {
        when(equipoRepository.findByCapitanIdAndEliminadoEnIsNull(eq(CAPITAN_ID), any())).thenReturn(Page.empty());

        equipoService.listarMios(CAPITAN_ID, PageRequest.of(1, 5, Sort.by(Sort.Direction.DESC, "id")));

        ArgumentCaptor<Pageable> pedida = ArgumentCaptor.forClass(Pageable.class);
        verify(equipoRepository).findByCapitanIdAndEliminadoEnIsNull(eq(CAPITAN_ID), pedida.capture());
        assertThat(pedida.getValue()).isEqualTo(PageRequest.of(1, 5, Sort.by(Sort.Direction.ASC, "nombre")));
    }

    @Test
    void cadaEquipoSeMuestraConSuIdYSuNombre() {
        Equipo halcones = new Equipo();
        ReflectionTestUtils.setField(halcones, "id", 30L);
        halcones.setNombre("Los Halcones");
        when(equipoRepository.findByCapitanIdAndEliminadoEnIsNull(eq(CAPITAN_ID), any()))
                .thenReturn(new PageImpl<>(List.of(halcones)));

        Page<EquipoResumen> mios = equipoService.listarMios(CAPITAN_ID, PageRequest.of(0, 20));

        assertThat(mios.getContent()).containsExactly(new EquipoResumen(30L, "Los Halcones"));
    }

    @Test
    void sinEquiposDevuelveUnaPaginaVacia() {
        when(equipoRepository.findByCapitanIdAndEliminadoEnIsNull(eq(CAPITAN_ID), any())).thenReturn(Page.empty());

        Page<EquipoResumen> mios = equipoService.listarMios(CAPITAN_ID, PageRequest.of(0, 20));

        assertThat(mios.getContent()).isEmpty();
        assertThat(mios.getTotalElements()).isZero();
    }
}
