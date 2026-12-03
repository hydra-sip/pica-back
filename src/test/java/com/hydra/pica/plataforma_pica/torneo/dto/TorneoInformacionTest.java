package com.hydra.pica.plataforma_pica.torneo.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import com.hydra.pica.plataforma_pica.torneo.domain.Cancha;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** El torneo como lo ve su organizador en el asistente (PICA-199). */
class TorneoInformacionTest {

    @Test
    void lasCanchasVanOrdenadasSinImportarLasMayusculas() {
        Torneo torneo = new Torneo();
        torneo.getCanchas().addAll(List.of(cancha(1L, "cancha 3"), cancha(2L, "Cancha 1"), cancha(3L, "CANCHA 2")));

        TorneoInformacion informacion = TorneoInformacion.de(torneo, List.of(), List.of(), BigDecimal.TEN);

        assertThat(informacion.canchas()).containsExactly("Cancha 1", "CANCHA 2", "cancha 3");
    }

    @Test
    void unBorradorSinFormatoTodaviaNoDiceElMinimoDeInscriptos() {
        Torneo torneo = new Torneo();
        torneo.setFormato(null);

        TorneoInformacion informacion = TorneoInformacion.de(torneo, List.of(), List.of(), BigDecimal.TEN);

        assertThat(informacion.inscriptosMinimos()).isNull();
        assertThat(informacion.pasoPendiente()).isEqualTo(1);
    }

    /** Con id: las canchas del torneo son un Set y se comparan por id. */
    private static Cancha cancha(Long id, String nombre) {
        Cancha cancha = new Cancha();
        ReflectionTestUtils.setField(cancha, "id", id);
        cancha.setNombre(nombre);
        return cancha;
    }
}
