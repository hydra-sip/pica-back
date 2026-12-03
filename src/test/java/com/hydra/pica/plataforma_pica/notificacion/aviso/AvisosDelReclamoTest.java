package com.hydra.pica.plataforma_pica.notificacion.aviso;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.equipo.repository.NominaRepository;
import com.hydra.pica.plataforma_pica.notificacion.domain.TipoNotificacion;
import com.hydra.pica.plataforma_pica.notificacion.service.NotificacionService;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoReclamo;
import com.hydra.pica.plataforma_pica.rifa.domain.EstadoRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.ReclamoRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.dto.DecisionReclamo;
import com.hydra.pica.plataforma_pica.rifa.event.FondosReclamoLiberados;
import com.hydra.pica.plataforma_pica.rifa.event.ReclamoRifaResuelto;
import com.hydra.pica.plataforma_pica.rifa.repository.NumeroRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.PremioRifaRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.ReclamoRifaRepository;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/** El resultado de un reclamo de rifa (HU-808): el fallo y la plata que le llega a cada uno. */
@ExtendWith(MockitoExtension.class)
class AvisosDelReclamoTest {

    @Mock private ReclamoRifaRepository reclamoRifaRepository;
    @Mock private RifaRepository rifaRepository;
    @Mock private PremioRifaRepository premioRifaRepository;
    @Mock private NumeroRepository numeroRepository;
    @Mock private NominaRepository nominaRepository;
    @Mock private NotificacionService notificacionService;
    @Mock private PlatformTransactionManager transacciones;

    private AvisosDelReclamo avisos;
    private Rifa rifa;

    @BeforeEach
    void rifaSorteada() {
        avisos = new AvisosDelReclamo(reclamoRifaRepository, rifaRepository, premioRifaRepository, numeroRepository,
                new AvisosDePartido(nominaRepository, notificacionService), transacciones);
        rifa = new Rifa();
        ReflectionTestUtils.setField(rifa, "id", 5L);
        rifa.setTitulo("Rifa Test");
        rifa.setOrganizador(Entidades.usuario(9L, "org"));
    }

    @Test
    void conFraudeConfirmadoElFalloLlegaAlReclamanteYAlOrganizador() {
        ReclamoRifa reclamo = new ReclamoRifa();
        reclamo.setRifa(rifa);
        reclamo.setUsuario(Entidades.usuario(2L, "reclamante"));
        when(reclamoRifaRepository.findDetalleById(3L)).thenReturn(Optional.of(reclamo));
        when(premioRifaRepository.buscarPorRifa(5L)).thenReturn(List.of());

        avisos.alResolverReclamo(new ReclamoRifaResuelto(3L, 5L, null, DecisionReclamo.FRAUDE_CONFIRMADO,
                EstadoReclamo.ACEPTADO, "El organizador conocía la semilla antes del cierre", false));

        String cuerpo = "Soporte resolvió el reclamo sobre la rifa \"Rifa Test\".\n\nFallo: Fraude confirmado: el reclamo"
                + " fue aceptado.\nJustificación:\nEl organizador conocía la semilla antes del cierre\n\nEsta resolución"
                + " cierra el proceso de disputa y no admite apelaciones.";
        Map<String, Object> datos = Map.of("reclamoId", 3L, "rifaId", 5L, "decision", "FRAUDE_CONFIRMADO");
        for (Long destinatario : List.of(2L, 9L)) {
            verify(notificacionService).notificar(destinatario, TipoNotificacion.RECLAMO_RESUELTO,
                    "Resolución del reclamo en la rifa Rifa Test", cuerpo, "/rifas/5", datos);
        }
        verifyNoMoreInteractions(notificacionService);
    }

    @Test
    void reclamoConFraude() {
        when(rifaRepository.findById(5L)).thenReturn(Optional.of(rifa));
        Map<Long, BigDecimal> acreditados = new LinkedHashMap<>();
        acreditados.put(2L, new BigDecimal("550.00"));
        acreditados.put(4L, new BigDecimal("550.00"));

        avisos.alLiberarFondos(new FondosReclamoLiberados(3L, 5L, null, EstadoRifa.CANCELADA, acreditados));

        for (Long comprador : List.of(2L, 4L)) {
            verify(notificacionService).notificar(comprador, TipoNotificacion.RECLAMO_RESUELTO,
                    "Se acreditaron $ 550,00 en tu billetera", "Por el fraude confirmado en la rifa \"Rifa Test\" la"
                            + " rifa se canceló y te devolvimos lo que pagaste: $ 550,00 en tu billetera.", "/billetera",
                    Map.of("reclamoId", 3L, "rifaId", 5L, "monto", new BigDecimal("550.00")));
        }
        verifyNoMoreInteractions(notificacionService);
    }

    @Test
    void sinFraudeAlGanadorSeLeLiberaElPremio() {
        when(rifaRepository.findById(5L)).thenReturn(Optional.of(rifa));

        avisos.alLiberarFondos(new FondosReclamoLiberados(3L, 5L, null, EstadoRifa.LIQUIDADA,
                Map.of(4L, new BigDecimal("1000.00"))));

        verify(notificacionService).notificar(4L, TipoNotificacion.RECLAMO_RESUELTO,
                "Se acreditaron $ 1.000,00 en tu billetera", "Se liberaron los fondos de la rifa \"Rifa Test\" tras la"
                        + " resolución del reclamo: se acreditaron $ 1.000,00 en tu billetera.", "/billetera",
                Map.of("reclamoId", 3L, "rifaId", 5L, "monto", new BigDecimal("1000.00")));
    }
}
