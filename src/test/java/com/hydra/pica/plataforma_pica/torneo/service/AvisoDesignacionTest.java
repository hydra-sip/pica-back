package com.hydra.pica.plataforma_pica.torneo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.Set;
import com.hydra.pica.plataforma_pica.common.email.EmailService;
import com.hydra.pica.plataforma_pica.torneo.domain.ArbitroDesignado;
import com.hydra.pica.plataforma_pica.torneo.domain.ArbitroDesignadoId;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoDesignacion;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.PermisoArbitro;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.event.ArbitroDesignadoEnTorneo;
import com.hydra.pica.plataforma_pica.torneo.repository.ArbitroDesignadoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** El mail al árbitro cuando lo designan (HU-807). */
@ExtendWith(MockitoExtension.class)
class AvisoDesignacionTest {

    private static final Long TORNEO_ID = 17L;
    private static final Long ARBITRO_ID = 7L;
    private static final ArbitroDesignadoId ID = new ArbitroDesignadoId(TORNEO_ID, ARBITRO_ID);

    @Mock private ArbitroDesignadoRepository arbitroRepository;
    @Mock private EmailService emailService;

    private AvisoDesignacion aviso;

    @BeforeEach
    void aviso() {
        aviso = new AvisoDesignacion(arbitroRepository, emailService, "https://pica.local");
    }

    @Test
    void alDesignarLeLlegaUnMailConElTorneoYLosPermisos() {
        when(arbitroRepository.findById(ID)).thenReturn(Optional.of(designacion(EstadoDesignacion.PENDIENTE)));

        aviso.avisarDesignacion(new ArbitroDesignadoEnTorneo(TORNEO_ID, ARBITRO_ID));

        ArgumentCaptor<String> texto = ArgumentCaptor.forClass(String.class);
        verify(emailService).enviarAviso(eq("juez_desig@example.com"), eq("Te designaron árbitro de Apertura F5"),
                texto.capture());
        assertThat(texto.getValue())
                .startsWith("org_desig Test te designó árbitro de Apertura F5.")
                .contains("Permisos propuestos: resolver objeciones.")
                .contains("https://pica.local/mis-designaciones");
    }

    @Test
    void siLoQuitaronAntesDeQueSalgaElAvisoNoLlegaElMail() {
        when(arbitroRepository.findById(ID)).thenReturn(Optional.empty());

        aviso.avisarDesignacion(new ArbitroDesignadoEnTorneo(TORNEO_ID, ARBITRO_ID));

        verifyNoInteractions(emailService);
    }

    @ParameterizedTest
    @EnumSource(value = EstadoDesignacion.class, names = {"ACEPTADO", "RECHAZADO"})
    void siYaRespondioNoLeLlegaElMailDeLaDesignacion(EstadoDesignacion estado) {
        when(arbitroRepository.findById(ID)).thenReturn(Optional.of(designacion(estado)));

        aviso.avisarDesignacion(new ArbitroDesignadoEnTorneo(TORNEO_ID, ARBITRO_ID));

        verify(emailService, never()).enviarAviso(anyString(), anyString(), anyString());
    }

    private static ArbitroDesignado designacion(EstadoDesignacion estado) {
        Torneo torneo = DatosDePrueba.torneo(TORNEO_ID, DatosDePrueba.usuario(1L, "org_desig"), EstadoTorneo.BORRADOR);
        torneo.setNombre("Apertura F5");
        ArbitroDesignado designacion = new ArbitroDesignado(torneo, DatosDePrueba.usuario(ARBITRO_ID, "juez_desig"),
                Set.of(PermisoArbitro.RESOLVER_OBJECIONES));
        designacion.setEstado(estado);
        return designacion;
    }
}
