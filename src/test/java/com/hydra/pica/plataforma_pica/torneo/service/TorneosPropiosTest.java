package com.hydra.pica.plataforma_pica.torneo.service;

import static com.hydra.pica.plataforma_pica.torneo.service.DatosDePrueba.error;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.control.service.ParametrosPlataforma;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.dto.TorneoInformacion;
import com.hydra.pica.plataforma_pica.torneo.repository.PremioRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

/** Cada organizador ve y edita solo sus torneos; el de otro es un 404 (PICA-199). */
@ExtendWith(MockitoExtension.class)
class TorneosPropiosTest {

    private static final Long TORNEO_ID = 17L;
    private static final Long ORGANIZADOR_ID = 1L;
    private static final Long OTRO_ID = 2L;

    @Mock private TorneoRepository torneoRepository;
    @Mock private PremioRepository premioRepository;
    @Mock private EdicionTorneo edicionTorneo;
    @Mock private ParametrosPlataforma parametrosPlataforma;

    @InjectMocks private TorneosPropios torneosPropios;

    private final Usuario organizador = DatosDePrueba.usuario(ORGANIZADOR_ID, "org");

    @Test
    void elTorneoDeOtroOrganizadorNoExiste() {
        when(torneoRepository.findByIdAndOrganizadorIdAndEliminadoEnIsNull(TORNEO_ID, OTRO_ID))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> torneosPropios.buscarPropio(OTRO_ID, TORNEO_ID))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.NOT_FOUND, CodigoError.TORNEO_NO_ENCONTRADO));
    }

    @Test
    void bloqueadoElTorneoDeOtroOrganizadorTampocoExiste() {
        when(torneoRepository.buscarBloqueado(TORNEO_ID)).thenReturn(Optional.of(torneo(EstadoTorneo.BORRADOR)));

        assertThatThrownBy(() -> torneosPropios.buscarBloqueado(OTRO_ID, TORNEO_ID))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.NOT_FOUND, CodigoError.TORNEO_NO_ENCONTRADO));
    }

    @Test
    void unTorneoDadoDeBajaNoExiste() {
        Torneo torneo = torneo(EstadoTorneo.INSCRIPCION_ABIERTA);
        torneo.setEliminadoEn(Instant.parse("2026-11-01T12:00:00Z"));
        when(torneoRepository.buscarBloqueado(TORNEO_ID)).thenReturn(Optional.of(torneo));

        assertThatThrownBy(() -> torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.NOT_FOUND, CodigoError.TORNEO_NO_ENCONTRADO));
    }

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = "BORRADOR", mode = EnumSource.Mode.EXCLUDE)
    void fueraDeBorradorLosPasosDelAsistenteNoSeModifican(EstadoTorneo estado) {
        when(torneoRepository.buscarBloqueado(TORNEO_ID)).thenReturn(Optional.of(torneo(estado)));

        assertThatThrownBy(() -> torneosPropios.buscarEditable(ORGANIZADOR_ID, TORNEO_ID))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.CONFLICT, CodigoError.TORNEO_NO_EDITABLE));
    }

    @Test
    void enBorradorLosGastosAdministrativosSonLosVigentes() {
        Torneo torneo = torneo(EstadoTorneo.BORRADOR);
        torneo.setValorInscripcion(new BigDecimal("20000"));
        when(parametrosPlataforma.gastosAdministrativos()).thenReturn(new BigDecimal("7.5"));
        when(premioRepository.findByTorneoIdOrderByIdPuestoAsc(TORNEO_ID)).thenReturn(List.of());
        when(edicionTorneo.bloqueados(torneo)).thenReturn(List.of());

        TorneoInformacion informacion = torneosPropios.informacion(torneo);

        assertThat(informacion.economia().pctGastosAdministrativos()).isEqualByComparingTo("7.5");
        assertThat(informacion.economia().totalAPagar()).isEqualByComparingTo("21500");
    }

    @Test
    void publicadoLosGastosAdministrativosSonLosSellados() {
        Torneo torneo = torneo(EstadoTorneo.INSCRIPCION_ABIERTA);
        torneo.setValorInscripcion(new BigDecimal("20000"));
        torneo.setPctGastosAdministrativos(new BigDecimal("7.5"));
        when(premioRepository.findByTorneoIdOrderByIdPuestoAsc(TORNEO_ID)).thenReturn(List.of());
        when(edicionTorneo.bloqueados(torneo)).thenReturn(List.of("disciplina"));

        TorneoInformacion informacion = torneosPropios.informacion(torneo);

        assertThat(informacion.economia().pctGastosAdministrativos()).isEqualByComparingTo("7.5");
        assertThat(informacion.camposBloqueados()).containsExactly("disciplina");
    }

    private Torneo torneo(EstadoTorneo estado) {
        return DatosDePrueba.torneo(TORNEO_ID, organizador, estado);
    }
}
