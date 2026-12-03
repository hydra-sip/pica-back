package com.hydra.pica.plataforma_pica.discord;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.FasePartido;
import com.hydra.pica.plataforma_pica.partido.domain.Grupo;
import com.hydra.pica.plataforma_pica.partido.domain.GrupoInscripcion;
import com.hydra.pica.plataforma_pica.partido.domain.Juega;
import com.hydra.pica.plataforma_pica.partido.domain.Lado;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import com.hydra.pica.plataforma_pica.partido.event.GruposSorteados;
import com.hydra.pica.plataforma_pica.partido.event.LlaveSorteada;
import com.hydra.pica.plataforma_pica.partido.event.PaseDirecto;
import com.hydra.pica.plataforma_pica.partido.event.ResultadoConfirmado;
import com.hydra.pica.plataforma_pica.partido.repository.GrupoInscripcionRepository;
import com.hydra.pica.plataforma_pica.partido.repository.JuegaRepository;
import com.hydra.pica.plataforma_pica.partido.repository.PartidoRepository;
import com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo;
import com.hydra.pica.plataforma_pica.torneo.domain.Reprogramacion;
import com.hydra.pica.plataforma_pica.torneo.domain.Torneo;
import com.hydra.pica.plataforma_pica.torneo.event.TorneoReprogramado;
import com.hydra.pica.plataforma_pica.torneo.event.WebhookDiscordGuardado;
import com.hydra.pica.plataforma_pica.torneo.repository.ReprogramacionRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * El texto de cada aviso al canal de Discord del torneo (PICA-369). Un torneo de 4 en curso: ana y beto juegan la
 * primera semifinal, carla y dani la segunda.
 */
@ExtendWith(MockitoExtension.class)
class AvisosDiscordTest {

    private static final String WEBHOOK = "https://discord.com/api/webhooks/1234567890/aBc-DeF_ghij";
    private static final String FIRMA = "\n**Copa Avisos** · http://localhost:5173/torneos/copa-avisos";

    @Mock private TorneoRepository torneoRepository;
    @Mock private PartidoRepository partidoRepository;
    @Mock private JuegaRepository juegaRepository;
    @Mock private GrupoInscripcionRepository grupoInscripcionRepository;
    @Mock private ReprogramacionRepository reprogramacionRepository;
    @Mock private CanalDiscord canal;

    private AvisosDiscord avisos;
    private Torneo torneo;
    private Partido semi;
    private Partido otraSemi;
    private Partido laFinal;
    private Inscripcion ana;
    private Inscripcion beto;
    private Inscripcion carla;
    private Inscripcion dani;

    @BeforeEach
    void enCurso() {
        avisos = new AvisosDiscord(torneoRepository, partidoRepository, juegaRepository, grupoInscripcionRepository,
                reprogramacionRepository, canal, "http://localhost:5173");
        torneo = new Torneo();
        ReflectionTestUtils.setField(torneo, "id", 1L);
        torneo.setNombre("Copa Avisos");
        torneo.setDisciplina("Fútbol");
        torneo.setSlug("copa-avisos");
        torneo.setEstado(EstadoTorneo.EN_CURSO);
        torneo.setDiscordWebhook(WEBHOOK);
        semi = partido(10L, 1, 1);
        otraSemi = partido(11L, 1, 2);
        laFinal = partido(20L, 2, 1);
        ana = inscripcion(101L, "ana");
        beto = inscripcion(102L, "beto");
        carla = inscripcion(103L, "carla");
        dani = inscripcion(104L, "dani");
    }

    // --- la llave ----------------------------------------------------------------

    @Test
    void regenerarlaPublicaQueSeVolvioASortear() {
        when(torneoRepository.findById(1L)).thenReturn(Optional.of(torneo));
        when(juegaRepository.delTorneo(1L)).thenReturn(List.of(new Juega(semi, ana, Lado.LOCAL),
                new Juega(semi, beto, Lado.VISITANTE), new Juega(otraSemi, carla, Lado.LOCAL),
                new Juega(otraSemi, dani, Lado.VISITANTE)));
        when(partidoRepository.rondasDelTorneo(1L)).thenReturn(2);

        avisos.avisar(new LlaveSorteada(1L, true));

        verify(canal).publicar(WEBHOOK, "🔁 La llave se volvió a sortear: los cruces de antes ya no valen.\n"
                + "**Semifinal**\n• ana Test vs beto Test\n• carla Test vs dani Test" + FIRMA);
    }

    @Test
    void conUnByeDiceQuienPasaDirecto() {
        when(torneoRepository.findById(1L)).thenReturn(Optional.of(torneo));
        when(juegaRepository.delTorneo(1L)).thenReturn(List.of(new Juega(semi, ana, Lado.LOCAL),
                new Juega(laFinal, ana, Lado.LOCAL), new Juega(otraSemi, beto, Lado.LOCAL),
                new Juega(otraSemi, carla, Lado.VISITANTE)));
        when(partidoRepository.rondasDelTorneo(1L)).thenReturn(2);

        avisos.avisar(new LlaveSorteada(1L, false));

        verify(canal).publicar(WEBHOOK, "🎲 La llave está armada.\n**Semifinal**\n• ana Test pasa directo\n"
                + "• beto Test vs carla Test" + FIRMA);
    }

    @Test
    void sinWebhookNoPublicaLaLlave() {
        torneo.setDiscordWebhook(null);
        when(torneoRepository.findById(1L)).thenReturn(Optional.of(torneo));

        avisos.avisar(new LlaveSorteada(1L, false));

        verifyNoInteractions(canal);
    }

    @Test
    void losCrucesQueNoEntranSeResumen() {
        List<String> lineas = IntStream.range(0, 100).mapToObj(i -> "• Jugador " + i + " vs Rival " + i).toList();

        String texto = AvisosDiscord.entrando(lineas, 300);

        assertThat(texto.length()).isLessThanOrEqualTo(300);
        assertThat(texto).startsWith("• Jugador 0 vs Rival 0").containsPattern("…y \\d+ cruces más$");
        assertThat(AvisosDiscord.entrando(lineas.subList(0, 2), 300)).doesNotContain("cruces más");
    }

    // --- los resultados ----------------------------------------------------------

    @Test
    void conElPartidoSiguienteCompletoSumaElCruceNuevo() {
        List<Juega> lados = List.of(lado(otraSemi, carla, Lado.LOCAL, 1, 4, false),
                lado(otraSemi, dani, Lado.VISITANTE, 1, 5, true));
        conResultado(otraSemi, lados);
        when(partidoRepository.findByTorneoIdAndRondaAndPosicion(1L, 2, 1)).thenReturn(Optional.of(laFinal));
        when(juegaRepository.delPartido(20L)).thenReturn(List.of(new Juega(laFinal, ana, Lado.LOCAL),
                new Juega(laFinal, dani, Lado.VISITANTE)));

        avisos.avisar(new ResultadoConfirmado(1L, 11L, 104L, false));

        verify(canal).publicar(WEBHOOK, "✅ **Semifinal**: **dani Test** le ganó 1–1 (penales 5–4) a carla Test.\n"
                + "dani Test pasa a **Final**.\n⚔️ **Final**: ana Test vs dani Test" + FIRMA);
    }

    @Test
    void unWalkoverNoTieneMarcador() {
        semi.setEstado(EstadoPartido.WALKOVER);
        conResultado(semi, List.of(lado(semi, ana, Lado.LOCAL, null, null, true),
                lado(semi, beto, Lado.VISITANTE, null, null, false)));
        when(partidoRepository.findByTorneoIdAndRondaAndPosicion(1L, 2, 1)).thenReturn(Optional.of(laFinal));
        when(juegaRepository.delPartido(20L)).thenReturn(List.of(new Juega(laFinal, ana, Lado.LOCAL)));

        avisos.avisar(new ResultadoConfirmado(1L, 10L, 101L, false));

        verify(canal).publicar(WEBHOOK, "✅ **Semifinal**: **ana Test** gana por walkover a beto Test.\n"
                + "ana Test pasa a **Final**." + FIRMA);
    }

    @Test
    void laFinalPublicaAlCampeon() {
        conResultado(laFinal, List.of(lado(laFinal, ana, Lado.LOCAL, 4, null, true),
                lado(laFinal, dani, Lado.VISITANTE, 2, null, false)));

        avisos.avisar(new ResultadoConfirmado(1L, 20L, 101L, true));

        verify(canal).publicar(WEBHOOK, "✅ **Final**: **ana Test** le ganó 4–2 a dani Test.\n"
                + "🏆 **ana Test** es campeón del torneo." + FIRMA);
    }

    @Test
    void unPaseDirectoTieneSuAviso() {
        when(partidoRepository.findById(20L)).thenReturn(Optional.of(laFinal));
        when(juegaRepository.delPartido(20L)).thenReturn(List.of(new Juega(laFinal, carla, Lado.VISITANTE)));
        when(partidoRepository.rondasDelTorneo(1L)).thenReturn(2);

        avisos.avisar(new PaseDirecto(1L, 20L, 103L));

        verify(canal).publicar(WEBHOOK,
                "⏭️ **carla Test** gana **Final** sin jugar: el otro cruce quedó sin ganador." + FIRMA);
    }

    @Test
    void despuesDelPaseDirectoALaFinalSoloSePublicaAlCampeon() {
        conResultado(laFinal, List.of(lado(laFinal, carla, Lado.VISITANTE, null, null, true)));

        avisos.avisar(new ResultadoConfirmado(1L, 20L, 103L, true));

        verify(canal).publicar(WEBHOOK, "🏆 **carla Test** es campeón del torneo." + FIRMA);
    }

    @Test
    void sinWebhookNoPublicaResultados() {
        torneo.setDiscordWebhook(null);
        when(partidoRepository.findById(10L)).thenReturn(Optional.of(semi));

        avisos.avisar(new ResultadoConfirmado(1L, 10L, 101L, false));

        verifyNoInteractions(canal);
    }

    // --- los grupos ---------------------------------------------------------------

    @Test
    void sortearLosGruposPublicaCadaGrupoConSusIntegrantes() {
        Grupo a = grupo(3L, "A");
        Grupo b = grupo(4L, "B");
        when(torneoRepository.findById(1L)).thenReturn(Optional.of(torneo));
        when(grupoInscripcionRepository.delTorneo(1L)).thenReturn(List.of(new GrupoInscripcion(a, ana),
                new GrupoInscripcion(a, beto), new GrupoInscripcion(b, carla), new GrupoInscripcion(b, dani)));

        avisos.avisar(new GruposSorteados(1L));

        verify(canal).publicar(WEBHOOK, "🎲 Los grupos están sorteados (semilla de drand, verificable en el portal).\n"
                + "• **Grupo A**: ana Test, beto Test\n• **Grupo B**: carla Test, dani Test" + FIRMA);
    }

    @Test
    void unEmpateDeGruposDiceElGrupoLaFechaYElMarcador() {
        Partido deGrupos = deGrupos();
        conResultado(deGrupos, List.of(lado(deGrupos, ana, Lado.LOCAL, 2, null, false),
                lado(deGrupos, beto, Lado.VISITANTE, 2, null, false)));

        avisos.avisar(new ResultadoConfirmado(1L, 30L, null, false));

        verify(canal).publicar(WEBHOOK, "✅ **Grupo A · Fecha 1**: **ana Test** empató 2–2 con **beto Test**." + FIRMA);
    }

    @Test
    void unaVictoriaDeGruposNoDiceAQueRondaPasa() {
        Partido deGrupos = deGrupos();
        conResultado(deGrupos, List.of(lado(deGrupos, ana, Lado.LOCAL, 3, null, true),
                lado(deGrupos, beto, Lado.VISITANTE, 1, null, false)));

        avisos.avisar(new ResultadoConfirmado(1L, 30L, 101L, false));

        verify(canal).publicar(WEBHOOK, "✅ **Grupo A · Fecha 1**: **ana Test** le ganó 3–1 a beto Test." + FIRMA);
    }

    // --- la reprogramación y el webhook --------------------------------------------------

    @Test
    void reprogramarPublicaLaNuevaFechaYElPlazoEnLaHoraDeArgentina() {
        when(reprogramacionRepository.findById(5L)).thenReturn(Optional.of(reprogramacion()));

        avisos.avisar(new TorneoReprogramado(1L, 5L));

        verify(canal).publicar(WEBHOOK, "📅 **Cambió la fecha**: del 10/03 a las 18:00 pasa al **30/03 a las 18:00**."
                + " Motivo: Lluvia\nQuien no pueda tiene hasta el 14/03 a las 23:59 para bajarse desde PICA y recuperar"
                + " la inscripción." + FIRMA);
    }

    @Test
    void sinWebhookNoPublicaLaReprogramacion() {
        torneo.setDiscordWebhook(null);
        when(reprogramacionRepository.findById(5L)).thenReturn(Optional.of(reprogramacion()));

        avisos.avisar(new TorneoReprogramado(1L, 5L));

        verifyNoInteractions(canal);
    }

    @Test
    void cambiarElWebhookPorOtroPublicaLaPruebaEnElNuevo() {
        String otro = "https://discord.com/api/webhooks/987/otroToken_wxyz";
        torneo.setDiscordWebhook(otro);
        when(torneoRepository.findById(1L)).thenReturn(Optional.of(torneo));

        avisos.avisar(new WebhookDiscordGuardado(1L));

        verify(canal).publicar(otro,
                "✅ PICA quedó conectado a este canal: acá van a llegar los avisos del torneo." + FIRMA);
    }

    @Test
    void sinSlugLaFirmaEsSoloElNombreDelTorneo() {
        torneo.setSlug(null);

        assertThat(avisos.firmado(torneo, "Hola")).isEqualTo("Hola\n**Copa Avisos**");
    }

    // --- datos --------------------------------------------------------------------

    private void conResultado(Partido partido, List<Juega> lados) {
        when(partidoRepository.findById(partido.getId())).thenReturn(Optional.of(partido));
        when(partidoRepository.rondasDelTorneo(1L)).thenReturn(2);
        when(juegaRepository.delPartido(partido.getId())).thenReturn(lados);
    }

    private Partido partido(long id, int ronda, int posicion) {
        Partido partido = new Partido();
        ReflectionTestUtils.setField(partido, "id", id);
        partido.setTorneo(torneo);
        partido.setRonda(ronda);
        partido.setPosicion(posicion);
        return partido;
    }

    private Partido deGrupos() {
        Partido partido = partido(30L, 1, 1);
        partido.setFase(FasePartido.GRUPOS);
        partido.setGrupo(grupo(3L, "A"));
        return partido;
    }

    private Grupo grupo(long id, String letra) {
        Grupo grupo = new Grupo(torneo, letra);
        ReflectionTestUtils.setField(grupo, "id", id);
        return grupo;
    }

    /** Se llama "{nombre} Test". */
    private Inscripcion inscripcion(long id, String nombre) {
        Persona persona = new Persona();
        persona.setNombres(nombre);
        persona.setApellidos("Test");
        Usuario usuario = new Usuario();
        usuario.setUsername(nombre);
        usuario.setPersona(persona);
        Inscripcion inscripcion = new Inscripcion();
        ReflectionTestUtils.setField(inscripcion, "id", id);
        inscripcion.setTorneo(torneo);
        inscripcion.setUsuario(usuario);
        return inscripcion;
    }

    private static Juega lado(Partido partido, Inscripcion inscripcion, Lado lado, Integer puntaje, Integer penales,
                              boolean ganador) {
        Juega juega = new Juega(partido, inscripcion, lado);
        juega.setPuntaje(puntaje);
        juega.setPenales(penales);
        juega.setEsGanador(ganador);
        return juega;
    }

    /** Del 10/03 a las 18:00 al 30/03 a las 18:00 (hora de Argentina), por lluvia; se pueden bajar hasta el 14/03. */
    private Reprogramacion reprogramacion() {
        Reprogramacion reprogramacion = new Reprogramacion();
        ReflectionTestUtils.setField(reprogramacion, "id", 5L);
        reprogramacion.setTorneo(torneo);
        reprogramacion.setFechaInicioAnterior(Instant.parse("2031-03-10T21:00:00Z"));
        reprogramacion.setFechaInicioNueva(Instant.parse("2031-03-30T21:00:00Z"));
        reprogramacion.setRechazoHasta(Instant.parse("2031-03-15T02:59:00Z"));
        reprogramacion.setMotivo("Lluvia");
        return reprogramacion;
    }
}
