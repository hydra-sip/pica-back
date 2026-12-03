package com.hydra.pica.plataforma_pica.partido.service;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.hydra.pica.plataforma_pica.notificacion.domain.TipoNotificacion;
import com.hydra.pica.plataforma_pica.notificacion.service.NotificacionService;
import com.hydra.pica.plataforma_pica.partido.domain.DefinicionEmpate;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.FasePartido;
import com.hydra.pica.plataforma_pica.partido.domain.Lado;
import com.hydra.pica.plataforma_pica.partido.domain.Objecion;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.dto.LadoBracket;
import com.hydra.pica.plataforma_pica.partido.dto.PartidoDetalle;
import com.hydra.pica.plataforma_pica.partido.event.ResultadoObjetado;
import com.hydra.pica.plataforma_pica.partido.repository.ObjecionRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.ArbitroDesignado;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.PermisoArbitro;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.repository.ArbitroDesignadoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** El aviso de una objeción (PICA-491): al organizador y a los árbitros que la pueden resolver. */
@ExtendWith(MockitoExtension.class)
class AvisoObjecionTest {

    @Mock private ObjecionRepository objecionRepository;
    @Mock private ArbitroDesignadoRepository arbitroDesignadoRepository;
    @Mock private PartidoService partidoService;
    @Mock private NotificacionService notificacionService;

    @InjectMocks private AvisoObjecion avisoObjecion;

    private Torneo torneo;
    private Partido partido;

    @BeforeEach
    void objetado() {
        torneo = Entidades.torneo(1L, Entidades.usuario(9L, "org"), EstadoTorneo.EN_CURSO);
        partido = Entidades.partido(10L, torneo, 1, 1);
        partido.setEstado(EstadoPartido.OBJETADO);
    }

    @Test
    void sinPermisoParaResolverNoLaRecibe() {
        Objecion objecion = new Objecion(partido);
        objecion.setMotivo("Terminó 1-2");
        when(objecionRepository.findById(10L)).thenReturn(Optional.of(objecion));
        when(arbitroDesignadoRepository.delTorneo(1L)).thenReturn(List.of(
                aceptado(6L, PermisoArbitro.CARGAR_RESULTADOS),
                aceptado(7L, PermisoArbitro.RESOLVER_OBJECIONES),
                new ArbitroDesignado(torneo, Entidades.usuario(8L, "pendiente"),
                        Set.of(PermisoArbitro.RESOLVER_OBJECIONES))));
        when(partidoService.detalle(partido, null)).thenReturn(detalle());

        avisoObjecion.avisar(new ResultadoObjetado(1L, 10L));

        String titulo = "Objetaron local Test vs visitante Test en Copa Test";
        String cuerpo = "Objetaron el resultado de Semifinal (local Test vs visitante Test) en Copa Test.\n\n"
                + "Motivo: Terminó 1-2\n\nQueda en suspenso hasta que lo resuelva un árbitro.";
        Map<String, Object> datos = Map.of("torneoId", 1L, "partidoId", 10L);
        for (Long destinatario : List.of(9L, 7L)) {
            verify(notificacionService).notificar(destinatario, TipoNotificacion.RESULTADO_OBJETADO, titulo, cuerpo,
                    "/torneos/1/objeciones", datos);
        }
        verifyNoMoreInteractions(notificacionService);
    }

    @Test
    void sinObjecionNoAvisaANadie() {
        when(objecionRepository.findById(10L)).thenReturn(Optional.empty());

        avisoObjecion.avisar(new ResultadoObjetado(1L, 10L));

        verifyNoInteractions(notificacionService);
    }

    private ArbitroDesignado aceptado(Long usuario, PermisoArbitro permiso) {
        ArbitroDesignado designado = new ArbitroDesignado(torneo, Entidades.usuario(usuario, "juez" + usuario),
                Set.of(permiso));
        designado.aceptar();
        return designado;
    }

    private static PartidoDetalle detalle() {
        return new PartidoDetalle(10L, 1L, "Copa Test", "copa-test", 1, "Semifinal", FasePartido.ELIMINACION, 1,
                EstadoPartido.OBJETADO, false, new LadoBracket(101L, "local Test", 2, null, true),
                new LadoBracket(102L, "visitante Test", 1, null, false), null, null, "juez Test", Lado.LOCAL, null,
                null, null, null, false, false,
                DefinicionEmpate.PENALES);
    }
}
