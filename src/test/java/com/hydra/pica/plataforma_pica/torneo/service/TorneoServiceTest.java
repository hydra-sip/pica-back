package com.hydra.pica.plataforma_pica.torneo.service;

import static com.hydra.pica.plataforma_pica.torneo.service.DatosDePrueba.error;
import static com.hydra.pica.plataforma_pica.torneo.service.DatosDePrueba.errores;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import com.hydra.pica.plataforma_pica.common.config.TorneoConfig.TorneoProperties;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ErrorCampo;
import com.hydra.pica.plataforma_pica.control.repository.AuditoriaRepository;
import com.hydra.pica.plataforma_pica.control.domain.AccionAuditoria;
import com.hydra.pica.plataforma_pica.control.domain.Auditoria;
import com.hydra.pica.plataforma_pica.control.service.ParametrosPlataforma;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.CriterioSinPresentes;
import com.hydra.pica.plataforma_pica.torneo.domain.Formato;
import com.hydra.pica.plataforma_pica.torneo.domain.Modalidad;
import com.hydra.pica.plataforma_pica.torneo.domain.ReglasGrupos;
import com.hydra.pica.plataforma_pica.torneo.domain.TipoParticipante;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.dto.InformacionTorneoRequest;
import com.hydra.pica.plataforma_pica.torneo.dto.CheckinTorneoRequest;
import com.hydra.pica.plataforma_pica.torneo.dto.OpcionesTorneo;
import com.hydra.pica.plataforma_pica.torneo.repository.CanchaRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.PremioRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.junit.jupiter.api.Test;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.auditing.AuditingHandler;
import org.springframework.http.HttpStatus;

/**
 * Los pasos 1 y 2 del asistente (HU-201) y la edición de un torneo publicado (HU-202): las validaciones entre campos
 * y lo que ya no se puede cambiar. Lo que guarda la base lo cubre TorneoServiceIntegracionTest.
 */
@ExtendWith(MockitoExtension.class)
class TorneoServiceTest {

    private static final Instant AHORA = Instant.parse("2026-12-01T12:00:00Z");
    private static final Instant AYER = AHORA.minus(1, ChronoUnit.DAYS);
    private static final Instant EN_UNA_SEMANA = AHORA.plus(7, ChronoUnit.DAYS);
    private static final Instant EN_DOS_SEMANAS = AHORA.plus(14, ChronoUnit.DAYS);
    private static final Instant EN_UN_MES = AHORA.plus(30, ChronoUnit.DAYS);
    private static final Long ORGANIZADOR_ID = 1L;
    private static final Long TORNEO_ID = 17L;
    private static final List<String> SELLADOS =
            List.of("disciplina", "formato", "reglasGrupos", "tipoParticipante", "reglamentoTexto");

    @Mock private TorneoRepository torneoRepository;
    @Mock private TorneosPropios torneosPropios;
    @Mock private EdicionTorneo edicionTorneo;
    @Mock private CanchaRepository canchaRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private ParametrosPlataforma parametrosPlataforma;
    @Mock private AuditingHandler auditingHandler;
    @Mock private AuditoriaRepository auditoriaRepository;
    @Mock private PremioRepository premioRepository;

    // --- fechas ----------------------------------------------------------------

    @Test
    void fechaDeInicioAnteriorAHoyEsInvalida() {
        assertThat(erroresAlCrear(conFechas(AYER, null, null)))
                .containsEntry("fechaInicio", ErrorCampo.Codigo.FECHAS_INVALIDAS);
    }

    @Test
    void fechaDeFinAnteriorAlInicioEsInvalida() {
        assertThat(erroresAlCrear(conFechas(EN_DOS_SEMANAS, EN_UNA_SEMANA, null)))
                .containsEntry("fechaFin", ErrorCampo.Codigo.FECHAS_INVALIDAS);
    }

    @Test
    void laInscripcionTieneQueCerrarAntesDelInicio() {
        assertThat(erroresAlCrear(conFechas(EN_UNA_SEMANA, EN_UN_MES, EN_DOS_SEMANAS)))
                .containsEntry("cierreInscripcionEn", ErrorCampo.Codigo.FECHAS_INVALIDAS);
    }

    @Test
    void laInscripcionTieneQueCerrarConElMargenAntesDelInicio() {
        when(parametrosPlataforma.margenCierreInicio()).thenReturn(Duration.ofMinutes(60));
        Instant cierre = EN_DOS_SEMANAS.minus(59, ChronoUnit.MINUTES);

        assertThat(erroresAlCrear(conFechas(EN_DOS_SEMANAS, EN_UN_MES, cierre)))
                .containsEntry("cierreInscripcionEn", ErrorCampo.Codigo.FECHAS_INVALIDAS);
    }

    @Test
    void conElMargenJustoLaInscripcionPuedeCerrar() {
        when(parametrosPlataforma.margenCierreInicio()).thenReturn(Duration.ofMinutes(60));
        Instant cierre = EN_DOS_SEMANAS.minus(60, ChronoUnit.MINUTES);

        Torneo creado = crear(conFechas(EN_DOS_SEMANAS, EN_UN_MES, cierre));

        assertThat(creado.getCierreInscripcionEn()).isEqualTo(cierre);
    }

    @Test
    void elMargenEsElDeLaPlataforma() {
        when(parametrosPlataforma.margenCierreInicio()).thenReturn(Duration.ZERO);

        Torneo creado = crear(conFechas(EN_DOS_SEMANAS, EN_UN_MES, EN_DOS_SEMANAS));

        assertThat(creado.getCierreInscripcionEn()).isEqualTo(EN_DOS_SEMANAS);
    }

    @ParameterizedTest(name = "{3}")
    @CsvSource({
            // el cierre después del inicio
            "-10080, 7200, -1440, cierreInscripcionEn",
            // el fin antes del inicio
            "-1440, -10080, -11520, fechaFin",
            // el margen de 60 minutos entre el cierre y el inicio
            "-1440, 7200, -1441, cierreInscripcionEn"
    })
    void sinValidarFechasElOrdenEntreLasFechasSeSigueExigiendo(long inicio, long fin, long cierre, String campo) {
        lenient().when(parametrosPlataforma.margenCierreInicio()).thenReturn(Duration.ofMinutes(60));
        InformacionTorneoRequest request = conFechas(AHORA.plus(inicio, ChronoUnit.MINUTES),
                AHORA.plus(fin, ChronoUnit.MINUTES), AHORA.plus(cierre, ChronoUnit.MINUTES));

        Throwable error = catchThrowable(() -> servicio(true).crear(ORGANIZADOR_ID, request));

        assertThat(errores(error)).containsEntry(campo, ErrorCampo.Codigo.FECHAS_INVALIDAS);
    }

    // --- sede, cupos y nómina --------------------------------------------------

    @Test
    void presencialSinSedeLaPide() {
        assertThat(erroresAlCrear(new InformacionTorneoRequest("Apertura F5", "Fútbol 5", null, null,
                Modalidad.PRESENCIAL, null, " ", null, null, null, null, null, null, null, null, null)))
                .containsEntry("sede", ErrorCampo.Codigo.REQUERIDO);
    }

    @Test
    void unTorneoOnlineNoTieneCanchas() {
        assertThat(erroresAlCrear(new InformacionTorneoRequest("Copa FIFA", "eSports", null, null, Modalidad.ONLINE,
                null, null, List.of("Cancha 1"), null, null, null, null, null, null, null, null)))
                .containsEntry("canchas", ErrorCampo.Codigo.VALOR_INVALIDO);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 65})
    void cupoMenorADosOMayorAlDeLaPlataformaEsInvalido(int cupo) {
        assertThat(erroresAlCrear(conCupos(cupo, null)))
                .containsEntry("cupoMaximo", ErrorCampo.Codigo.RANGO_INVALIDO);
    }

    @Test
    void elCupoDeLaPlataformaEntra() {
        Torneo creado = crear(conCupos(64, 2));

        assertThat(creado.getCupoMaximo()).isEqualTo(64);
    }

    @Test
    void elMinimoParaIniciarNoPuedeSuperarAlCupo() {
        assertThat(erroresAlCrear(conCupos(8, 10)))
                .containsEntry("cupoMinimo", ErrorCampo.Codigo.RANGO_INVALIDO);
    }

    @Test
    void laNominaNoPuedeSerMenorQueElTamanioDeEquipo() {
        assertThat(erroresAlCrear(conNomina(TipoParticipante.EQUIPO, 5, 4)))
                .containsEntry("nominaMaxima", ErrorCampo.Codigo.RANGO_INVALIDO);
    }

    @Test
    void unTorneoIndividualNoTieneTamanioDeEquipo() {
        assertThat(erroresAlCrear(conNomina(TipoParticipante.INDIVIDUAL, 5, null)))
                .containsEntry("tamanioEquipo", ErrorCampo.Codigo.VALOR_INVALIDO);
    }

    @Test
    void enBorradorUnTorneoPorEquiposPuedeNoTenerNominaTodavia() {
        Torneo creado = crear(conNomina(TipoParticipante.EQUIPO, 5, null));

        assertThat(creado.getTamanioEquipo()).isEqualTo(5);
        assertThat(creado.getNominaMaxima()).isNull();
    }

    // --- fase de grupos (CR-02) -------------------------------------------------

    @Test
    void enEliminacionDirectaNoHayReglasDeGrupos() {
        assertThat(erroresAlCrear(new InformacionTorneoRequest("Apertura F5", "Fútbol 5", null,
                Formato.ELIMINACION_DIRECTA, ReglasGrupos.POR_DEFECTO, null, null, null, null, null, null, null, null,
                null, null, null, null, Map.of())))
                .containsEntry("reglasGrupos", ErrorCampo.Codigo.VALOR_INVALIDO);
    }

    @ParameterizedTest(name = "{4}")
    @CsvSource({
            "9, 2, 3, 1, reglasGrupos.tamanioGrupo",
            "4, 4, 3, 1, reglasGrupos.clasificanPorGrupo",
            "4, 2, 3, 3, reglasGrupos.puntosEmpate",
            "4, 2, 0, 0, reglasGrupos.puntosVictoria"
    })
    void lasReglasDeGruposTienenSusRangos(int tamanio, int pasan, int victoria, int empate, String campo) {
        assertThat(erroresAlCrear(conGrupos(new ReglasGrupos(tamanio, pasan, victoria, empate), null, null)))
                .containsEntry(campo, ErrorCampo.Codigo.RANGO_INVALIDO);
    }

    @Test
    void elCupoMaximoEsUnaCantidadJustaDeGrupos() {
        assertThat(erroresAlCrear(conGrupos(null, 10, null)))
                .containsEntry("cupoMaximo", ErrorCampo.Codigo.RANGO_INVALIDO);
    }

    @Test
    void losQuePasanALaLlaveSonPotenciaDeDos() {
        // 3 grupos de 4 y pasan 2: 6 a la llave
        assertThat(erroresAlCrear(conGrupos(null, 12, null)))
                .containsEntry("reglasGrupos.clasificanPorGrupo", ErrorCampo.Codigo.RANGO_INVALIDO);
    }

    @Test
    void elCupoMinimoDejaEnCadaGrupoUnoMasQueLosQuePasan() {
        // 4 grupos y pasan 2: hacen falta 12
        assertThat(erroresAlCrear(conGrupos(null, 16, 11)))
                .containsEntry("cupoMinimo", ErrorCampo.Codigo.RANGO_INVALIDO);
    }

    // --- opciones ----------------------------------------------------------------

    @Test
    void opcionesTraeLasDisciplinasSugeridasYElCupoDeLaPlataforma() {
        when(parametrosPlataforma.gastosAdministrativos()).thenReturn(BigDecimal.TEN);
        when(parametrosPlataforma.margenCierreInicio()).thenReturn(Duration.ofMinutes(60));
        when(parametrosPlataforma.checkinDuracionMaxima()).thenReturn(Duration.ofMinutes(30));

        OpcionesTorneo opciones = servicio(false).opciones(null);

        assertThat(opciones.disciplinas()).extracting(OpcionesTorneo.Disciplina::nombre).contains("Fútbol 5", "Ajedrez");
        assertThat(opciones.formatos()).filteredOn(OpcionesTorneo.FormatoOpcion::disponible)
                .extracting(OpcionesTorneo.FormatoOpcion::codigo)
                .containsExactly("ELIMINACION_DIRECTA", "GRUPOS_Y_ELIMINACION");
        assertThat(opciones.modalidades()).containsExactly(Modalidad.PRESENCIAL, Modalidad.ONLINE);
        assertThat(opciones.cupoMaximo()).isEqualTo(64);
        assertThat(opciones.pctGastosAdministrativos()).isEqualByComparingTo("10");
        assertThat(opciones.canchas()).isEmpty();
        assertThat(opciones.sinValidarFechas()).isFalse();
    }

    @Test
    void lasOpcionesDelTorneoAvisanQueElFlagEstaPrendido() {
        when(parametrosPlataforma.gastosAdministrativos()).thenReturn(BigDecimal.TEN);
        when(parametrosPlataforma.margenCierreInicio()).thenReturn(Duration.ofMinutes(60));
        when(parametrosPlataforma.checkinDuracionMaxima()).thenReturn(Duration.ofMinutes(30));

        OpcionesTorneo opciones = servicio(true).opciones(null);

        assertThat(opciones.sinValidarFechas()).isTrue();
    }

    // --- editar un torneo publicado (HU-202) ------------------------------------

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = {"EN_CURSO", "FINALIZADO", "CANCELACION_EN_REVISION", "CANCELADO"})
    void empezadoOTerminadoNoSeModifica(EstadoTorneo estado) {
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(publicado(estado));

        assertThatThrownBy(() -> servicio(false).actualizarInformacion(ORGANIZADOR_ID, TORNEO_ID, edicion(d -> { })))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.CONFLICT, CodigoError.TORNEO_NO_EDITABLE));
    }

    @Test
    void laParteEconomicaNoSeCambiaDesdeEstaEdicion() {
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID))
                .thenReturn(publicado(EstadoTorneo.INSCRIPCION_ABIERTA));

        Throwable error = catchThrowable(() -> servicio(false).actualizarInformacion(ORGANIZADOR_ID, TORNEO_ID,
                edicion(d -> d.otros = Map.of("valorInscripcion", 5000))));

        assertThat(errores(error)).containsEntry("valorInscripcion", ErrorCampo.Codigo.VALOR_INVALIDO);
    }

    @Test
    void publicadoNuncaCambiaLaDisciplinaNiElReglamento() {
        Torneo torneo = publicado(EstadoTorneo.INSCRIPCION_ABIERTA);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(edicionTorneo.bloqueados(torneo)).thenReturn(SELLADOS);

        assertThatThrownBy(() -> servicio(false).actualizarInformacion(ORGANIZADOR_ID, TORNEO_ID, edicion(d -> {
            d.disciplina = "Pádel";
            d.reglamento = "Otro reglamento";
        })))
                .isInstanceOfSatisfying(ApiException.class, campos(List.of("disciplina", "reglamentoTexto")));
    }

    @Test
    void conInscripcionesPagasSiguenElNombreLaDescripcionYElCupoMaximo() {
        Torneo torneo = publicado(EstadoTorneo.INSCRIPCION_ABIERTA);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(edicionTorneo.bloqueados(torneo)).thenReturn(List.of("disciplina", "formato", "reglasGrupos",
                "modalidad", "tipoParticipante", "sede", "canchas", "fechaInicio", "fechaFin", "cierreInscripcionEn",
                "reglamentoTexto", "cupoMinimo", "tamanioEquipo", "nominaMaxima"));
        when(edicionTorneo.inscriptos(TORNEO_ID)).thenReturn(1L);

        Torneo editado = actualizar(edicion(d -> {
            d.nombre = "Apertura F5 2026";
            d.descripcion = "Con premios para el podio";
            d.cupoMaximo = 20;
        }));

        assertThat(editado.getNombre()).isEqualTo("Apertura F5 2026");
        assertThat(editado.getDescripcion()).isEqualTo("Con premios para el podio");
        assertThat(editado.getCupoMaximo()).isEqualTo(20);
        // el enlace público no cambia con el nombre
        assertThat(editado.getSlug()).isEqualTo("apertura-edicion");
    }

    @Test
    void elCupoNoBajaDeLosYaInscriptos() {
        Torneo torneo = publicado(EstadoTorneo.INSCRIPCION_ABIERTA);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(edicionTorneo.bloqueados(torneo)).thenReturn(SELLADOS);
        when(edicionTorneo.inscriptos(TORNEO_ID)).thenReturn(3L);

        Throwable error = catchThrowable(() -> servicio(false).actualizarInformacion(ORGANIZADOR_ID, TORNEO_ID,
                edicion(d -> d.cupoMaximo = 2)));

        assertThat(errores(error)).containsEntry("cupoMaximo", ErrorCampo.Codigo.RANGO_INVALIDO);
    }

    // PICA-548: con 4 puestos con premio, un cupo de 3 dejaba el 4.º premio sin nadie que pudiera ganarlo
    @Test
    void elCupoNoBajaDeLosPuestosConPremio() {
        Torneo torneo = publicado(EstadoTorneo.INSCRIPCION_ABIERTA);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(edicionTorneo.bloqueados(torneo)).thenReturn(SELLADOS);
        when(edicionTorneo.inscriptos(TORNEO_ID)).thenReturn(0L);
        when(premioRepository.countByTorneoId(TORNEO_ID)).thenReturn(4L);

        Throwable error = catchThrowable(() -> servicio(false).actualizarInformacion(ORGANIZADOR_ID, TORNEO_ID,
                edicion(d -> d.cupoMaximo = 3)));

        assertThat(errores(error)).containsEntry("cupoMaximo", ErrorCampo.Codigo.RANGO_INVALIDO);
    }

    @Test
    void elCupoPuedeQuedarJustoEnLosYaInscriptos() {
        Torneo torneo = publicado(EstadoTorneo.INSCRIPCION_ABIERTA);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(edicionTorneo.bloqueados(torneo)).thenReturn(SELLADOS);
        when(edicionTorneo.inscriptos(TORNEO_ID)).thenReturn(3L);

        Torneo editado = actualizar(edicion(d -> d.cupoMaximo = 3));

        assertThat(editado.getCupoMaximo()).isEqualTo(3);
    }

    @Test
    void conElCierreVencidoSeGuardaSiNoLoCambia() {
        Torneo torneo = publicado(EstadoTorneo.INSCRIPCION_ABIERTA);
        torneo.setCierreInscripcionEn(AYER);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(edicionTorneo.bloqueados(torneo)).thenReturn(SELLADOS);

        Torneo editado = actualizar(edicion(d -> {
            d.cierre = AYER;
            d.nombre = "Apertura F5 2026";
        }));

        assertThat(editado.getNombre()).isEqualTo("Apertura F5 2026");
        assertThat(editado.getCierreInscripcionEn()).isEqualTo(AYER);
    }

    @Test
    void publicadoNoSeVaciaLoQuePediaLaPublicacion() {
        Torneo torneo = publicado(EstadoTorneo.INSCRIPCION_ABIERTA);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(edicionTorneo.bloqueados(torneo)).thenReturn(SELLADOS);

        Throwable error = catchThrowable(() -> servicio(false).actualizarInformacion(ORGANIZADOR_ID, TORNEO_ID,
                edicion(d -> {
                    d.fechaInicio = null;
                    d.cupoMinimo = null;
                })));

        assertThat(errores(error))
                .containsEntry("fechaInicio", ErrorCampo.Codigo.REQUERIDO)
                .containsEntry("cupoMinimo", ErrorCampo.Codigo.REQUERIDO);
    }

    // --- check-in (HU-308, HU-309) ------------------------------------------------

    @Test
    void elCheckinDeUnTorneoAjenoNoSeEncuentra() {
        Torneo ajeno = DatosDePrueba.torneo(TORNEO_ID, DatosDePrueba.usuario(99L, "otro_org"),
                EstadoTorneo.INSCRIPCION_ABIERTA);
        when(torneoRepository.buscarBloqueado(TORNEO_ID)).thenReturn(Optional.of(ajeno));
        TorneoService service = servicio(false,
                new TorneosPropios(torneoRepository, premioRepository, edicionTorneo, parametrosPlataforma));

        assertThatThrownBy(() -> service.configurarCheckin(ORGANIZADOR_ID, TORNEO_ID, new CheckinTorneoRequest(30, 10)))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.NOT_FOUND, CodigoError.TORNEO_NO_ENCONTRADO));
        assertThat(ajeno.getCheckinDuracionMin()).isNull();
    }

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = {"BORRADOR", "FINALIZADO", "CANCELACION_EN_REVISION", "CANCELADO"})
    void sinPublicarOTerminadoNoSeConfiguraElCheckin(EstadoTorneo estado) {
        Torneo torneo = publicado(estado);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);

        assertThatThrownBy(() -> configurarCheckin(30, 10, null))
                .isInstanceOfSatisfying(ApiException.class, error(HttpStatus.CONFLICT, CodigoError.TORNEO_NO_EDITABLE));
        assertThat(torneo.getCheckinDuracionMin()).isNull();
        verifyNoInteractions(auditoriaRepository);
    }

    @ParameterizedTest
    @EnumSource(value = EstadoTorneo.class, names = {"INSCRIPCION_ABIERTA", "INSCRIPCION_CERRADA", "EN_CURSO"})
    void publicadoSeConfiguraLaVentanaYQuedaAuditadaSinTocarElBracket(EstadoTorneo estado) {
        Torneo torneo = publicado(estado);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(parametrosPlataforma.checkinDuracionMaxima()).thenReturn(Duration.ofMinutes(60));

        configurarCheckin(30, 10, null);

        assertThat(torneo.getCheckinMinAntes()).isEqualTo(30);
        assertThat(torneo.getCheckinDuracionMin()).isEqualTo(10);
        assertThat(torneo.getCheckinSinPresentes()).isEqualTo(CriterioSinPresentes.REPROGRAMAR);
        ArgumentCaptor<Auditoria> auditoria = ArgumentCaptor.forClass(Auditoria.class);
        verify(auditoriaRepository).save(auditoria.capture());
        assertThat(auditoria.getValue().getAccion()).isEqualTo(AccionAuditoria.MODIFICACION);
        assertThat(auditoria.getValue().getEntidadId()).isEqualTo(String.valueOf(TORNEO_ID));
        assertThat(auditoria.getValue().getDetalle()).containsEntry("cambio", "CHECKIN")
                .containsEntry("minAntes", 30).containsEntry("duracion", 10).containsEntry("sinPresentes", "REPROGRAMAR");
        verify(torneoRepository, never()).subirVersionBracket(anyLong());
    }

    @Test
    void sinCriterioSinPresentesQuedaElVigente() {
        Torneo torneo = publicado(EstadoTorneo.INSCRIPCION_ABIERTA);
        torneo.setCheckinSinPresentes(CriterioSinPresentes.DESCALIFICAR_AMBOS);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(parametrosPlataforma.checkinDuracionMaxima()).thenReturn(Duration.ofMinutes(60));

        configurarCheckin(20, 15, null);

        assertThat(torneo.getCheckinSinPresentes()).isEqualTo(CriterioSinPresentes.DESCALIFICAR_AMBOS);
        assertThat(torneo.getCheckinDuracionMin()).isEqualTo(15);
    }

    @Test
    void elCriterioSinPresentesQueVieneReemplazaAlVigente() {
        Torneo torneo = publicado(EstadoTorneo.EN_CURSO);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(parametrosPlataforma.checkinDuracionMaxima()).thenReturn(Duration.ofMinutes(60));

        configurarCheckin(30, 30, "DESCALIFICAR_AMBOS");

        assertThat(torneo.getCheckinSinPresentes()).isEqualTo(CriterioSinPresentes.DESCALIFICAR_AMBOS);
    }

    @ParameterizedTest(name = "minAntes={0}, duracion={1} → {2}")
    @CsvSource({
            "30, 0, duracion",
            "30, -5, duracion",
            "0, 10, minAntes"
    })
    void lasDuracionesTienenQueSerPositivas(int minAntes, int duracion, String campo) {
        assertThat(erroresDelCheckin(minAntes, duracion, null)).containsEntry(campo, ErrorCampo.Codigo.RANGO_INVALIDO);
    }

    @Test
    void laVentanaNoPuedeLlegarAlCruce() {
        assertThat(erroresDelCheckin(30, 31, null)).containsEntry("duracion", ErrorCampo.Codigo.VENTANA_INVALIDA);
    }

    @Test
    void laVentanaNoPasaElMaximoDeLaPlataforma() {
        Torneo torneo = publicado(EstadoTorneo.INSCRIPCION_ABIERTA);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(parametrosPlataforma.checkinDuracionMaxima()).thenReturn(Duration.ofMinutes(15));

        Throwable error = catchThrowable(() -> configurarCheckin(30, 20, null));

        assertThat(error).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getPropiedades().get("errores"))
                .asInstanceOf(InstanceOfAssertFactories.LIST)
                .containsExactly(new ErrorCampo("duracion", ErrorCampo.Codigo.RANGO_INVALIDO,
                        "La plataforma admite hasta 15 minutos de ventana")));
        assertThat(torneo.getCheckinDuracionMin()).isNull();
    }

    @Test
    void unCriterioSinPresentesQueNoExisteEsInvalido() {
        assertThat(erroresDelCheckin(30, 10, "SORTEAR")).containsEntry("sinPresentes", ErrorCampo.Codigo.VALOR_INVALIDO);
    }

    // --- ayudas ------------------------------------------------------------------

    private TorneoService servicio(boolean sinValidarFechas) {
        return servicio(sinValidarFechas, torneosPropios);
    }

    private TorneoService servicio(boolean sinValidarFechas, TorneosPropios propios) {
        return new TorneoService(torneoRepository, propios, edicionTorneo, canchaRepository, premioRepository,
                usuarioRepository,
                new TorneoProperties(64, sinValidarFechas), parametrosPlataforma, auditingHandler, auditoriaRepository,
                Clock.fixed(AHORA, ZoneOffset.UTC));
    }

    private void configurarCheckin(int minAntes, int duracion, String sinPresentes) {
        servicio(false).configurarCheckin(ORGANIZADOR_ID, TORNEO_ID,
                new CheckinTorneoRequest(minAntes, duracion, sinPresentes));
    }

    /** Los errores del check-in en un torneo con la inscripción abierta y una hora de máximo. */
    private Map<String, ErrorCampo.Codigo> erroresDelCheckin(int minAntes, int duracion, String sinPresentes) {
        Torneo torneo = publicado(EstadoTorneo.INSCRIPCION_ABIERTA);
        when(torneosPropios.buscarBloqueado(ORGANIZADOR_ID, TORNEO_ID)).thenReturn(torneo);
        when(parametrosPlataforma.checkinDuracionMaxima()).thenReturn(Duration.ofMinutes(60));

        Map<String, ErrorCampo.Codigo> errores = errores(catchThrowable(() -> configurarCheckin(minAntes, duracion, sinPresentes)));

        assertThat(torneo.getCheckinDuracionMin()).isNull();
        verifyNoInteractions(auditoriaRepository);
        return errores;
    }

    private Map<String, ErrorCampo.Codigo> erroresAlCrear(InformacionTorneoRequest request) {
        return errores(catchThrowable(() -> servicio(false).crear(ORGANIZADOR_ID, request)));
    }

    /** Lo que se guardó al crear el borrador. */
    private Torneo crear(InformacionTorneoRequest request) {
        servicio(false).crear(ORGANIZADOR_ID, request);
        ArgumentCaptor<Torneo> guardado = ArgumentCaptor.forClass(Torneo.class);
        verify(torneoRepository).saveAndFlush(guardado.capture());
        return guardado.getValue();
    }

    /** Lo que se guardó al editar el torneo. */
    private Torneo actualizar(InformacionTorneoRequest request) {
        servicio(false).actualizarInformacion(ORGANIZADOR_ID, TORNEO_ID, request);
        ArgumentCaptor<Torneo> guardado = ArgumentCaptor.forClass(Torneo.class);
        verify(torneoRepository).saveAndFlush(guardado.capture());
        return guardado.getValue();
    }

    private static Consumer<ApiException> campos(List<String> bloqueados) {
        return e -> {
            assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(e.getCodigo()).isEqualTo(CodigoError.CAMPOS_BLOQUEADOS);
            assertThat(e.getPropiedades()).containsEntry("campos", bloqueados);
        };
    }

    private static InformacionTorneoRequest conFechas(Instant inicio, Instant fin, Instant cierre) {
        return new InformacionTorneoRequest("Apertura F5", "Fútbol 5", null, null, null, null, null, null, inicio,
                fin, cierre, null, null, null, null, null);
    }

    private static InformacionTorneoRequest conCupos(Integer maximo, Integer minimo) {
        return new InformacionTorneoRequest("Apertura F5", "Fútbol 5", null, null, null, null, null, null, null, null,
                null, null, maximo, minimo, null, null);
    }

    private static InformacionTorneoRequest conNomina(TipoParticipante tipo, Integer tamanio, Integer nomina) {
        return new InformacionTorneoRequest("Apertura F5", "Fútbol 5", null, null, null, tipo, null, null, null, null,
                null, null, null, null, tamanio, nomina);
    }

    private static InformacionTorneoRequest conGrupos(ReglasGrupos reglas, Integer maximo, Integer minimo) {
        return new InformacionTorneoRequest("Copa con grupos", "Fútbol 5", null, Formato.GRUPOS_Y_ELIMINACION, reglas,
                null, null, null, null, null, null, null, null, maximo, minimo, null, null, Map.of());
    }

    /** Un torneo publicado con los mismos datos que {@link #edicion} manda sin cambios. */
    private static Torneo publicado(EstadoTorneo estado) {
        Datos d = new Datos();
        Torneo torneo = DatosDePrueba.torneo(TORNEO_ID, DatosDePrueba.usuario(ORGANIZADOR_ID, "org"), estado);
        torneo.setNombre(d.nombre);
        torneo.setDisciplina(d.disciplina);
        torneo.setModalidad(Modalidad.PRESENCIAL);
        torneo.setTipoParticipante(TipoParticipante.INDIVIDUAL);
        torneo.setSede(d.sede);
        torneo.setFechaInicio(d.fechaInicio);
        torneo.setFechaFin(EN_UN_MES);
        torneo.setCierreInscripcionEn(d.cierre);
        torneo.setReglamentoTexto(d.reglamento);
        torneo.setCupoMaximo(d.cupoMaximo);
        torneo.setCupoMinimo(d.cupoMinimo);
        torneo.setSlug("apertura-edicion");
        return torneo;
    }

    private static InformacionTorneoRequest edicion(Consumer<Datos> cambios) {
        Datos d = new Datos();
        cambios.accept(d);
        return new InformacionTorneoRequest(d.nombre, d.disciplina, d.descripcion, null, null, Modalidad.PRESENCIAL,
                TipoParticipante.INDIVIDUAL, d.sede, List.of(), d.fechaInicio, EN_UN_MES, d.cierre, d.reglamento,
                d.cupoMaximo, d.cupoMinimo, null, null, d.otros);
    }

    private static final class Datos {
        String nombre = "Apertura F5";
        String disciplina = "Fútbol 5";
        String descripcion;
        String sede = "Club Mercedes";
        Instant fechaInicio = EN_DOS_SEMANAS;
        Instant cierre = EN_UNA_SEMANA;
        String reglamento = "Dos tiempos de 20 minutos";
        Integer cupoMaximo = 16;
        Integer cupoMinimo = 2;
        Map<String, Object> otros = Map.of();
    }
}
