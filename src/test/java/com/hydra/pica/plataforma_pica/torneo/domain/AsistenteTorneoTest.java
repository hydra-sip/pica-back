package com.hydra.pica.plataforma_pica.torneo.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** El paso donde se reabre el asistente de crear torneo (HU-201). */
class AsistenteTorneoTest {

    private static final Instant CIERRE = Instant.parse("2026-12-10T12:00:00Z");
    private static final Instant INICIO = Instant.parse("2026-12-15T12:00:00Z");

    @Test
    void fueraDeBorradorNoHayPasoPendiente() {
        Torneo torneo = completo();
        torneo.setEstado(EstadoTorneo.INSCRIPCION_ABIERTA);

        assertThat(AsistenteTorneo.pasoPendiente(torneo)).isNull();
    }

    @Test
    void soloConElNombreYLaDisciplinaElPasoPendienteEsElUno() {
        Torneo torneo = new Torneo();
        torneo.setNombre("Apertura F5");
        torneo.setDisciplina("Fútbol 5");

        assertThat(AsistenteTorneo.pasoPendiente(torneo)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"modalidad", "tipoParticipante", "sede", "fechaInicio", "cierreInscripcionEn",
            "reglamento"})
    void sinUnDatoGeneralElPasoPendienteEsElUno(String falta) {
        Torneo torneo = completo();
        switch (falta) {
            case "modalidad" -> torneo.setModalidad(null);
            case "tipoParticipante" -> torneo.setTipoParticipante(null);
            case "sede" -> torneo.setSede(null);
            case "fechaInicio" -> torneo.setFechaInicio(null);
            case "cierreInscripcionEn" -> torneo.setCierreInscripcionEn(null);
            default -> torneo.setReglamentoTexto(null);
        }

        assertThat(AsistenteTorneo.pasoPendiente(torneo)).isEqualTo(1);
    }

    @Test
    void unTorneoOnlineNoNecesitaSede() {
        Torneo torneo = completo();
        torneo.setModalidad(Modalidad.ONLINE);
        torneo.setSede(null);

        assertThat(AsistenteTorneo.datosGeneralesCompletos(torneo)).isTrue();
    }

    @Test
    void elReglamentoEnPdfAlcanzaSinElTexto() {
        Torneo torneo = completo();
        torneo.setReglamentoTexto(null);
        torneo.setReglamentoUrl("https://pica.local/reglamento.pdf");

        assertThat(AsistenteTorneo.datosGeneralesCompletos(torneo)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"cupoMaximo", "cupoMinimo", "tamanioEquipo", "nominaMaxima"})
    void conLosDatosGeneralesYSinUnCupoElPasoPendienteEsElDos(String falta) {
        Torneo torneo = completo();
        switch (falta) {
            case "cupoMaximo" -> torneo.setCupoMaximo(null);
            case "cupoMinimo" -> torneo.setCupoMinimo(null);
            case "tamanioEquipo" -> torneo.setTamanioEquipo(null);
            default -> torneo.setNominaMaxima(null);
        }

        assertThat(AsistenteTorneo.pasoPendiente(torneo)).isEqualTo(2);
    }

    @Test
    void unTorneoIndividualNoNecesitaNomina() {
        Torneo torneo = completo();
        torneo.setTipoParticipante(TipoParticipante.INDIVIDUAL);
        torneo.setTamanioEquipo(null);
        torneo.setNominaMaxima(null);

        assertThat(AsistenteTorneo.cuposCompletos(torneo)).isTrue();
    }

    @Test
    void conLosDosPasosCompletosElPasoPendienteEsElTres() {
        Torneo torneo = completo();

        assertThat(AsistenteTorneo.pasoPendiente(torneo)).isEqualTo(3);
    }

    /** Un borrador presencial por equipos con los pasos 1 y 2 completos. */
    private static Torneo completo() {
        Torneo torneo = new Torneo();
        torneo.setNombre("Apertura F5");
        torneo.setDisciplina("Fútbol 5");
        torneo.setModalidad(Modalidad.PRESENCIAL);
        torneo.setTipoParticipante(TipoParticipante.EQUIPO);
        torneo.setSede("Club Mercedes");
        torneo.setFechaInicio(INICIO);
        torneo.setCierreInscripcionEn(CIERRE);
        torneo.setReglamentoTexto("Dos tiempos de 20 minutos");
        torneo.setCupoMaximo(16);
        torneo.setCupoMinimo(12);
        torneo.setTamanioEquipo(5);
        torneo.setNominaMaxima(10);
        return torneo;
    }
}
