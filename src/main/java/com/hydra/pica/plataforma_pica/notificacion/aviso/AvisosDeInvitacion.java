package com.hydra.pica.plataforma_pica.notificacion.aviso;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.hydra.pica.plataforma_pica.inscripcion.domain.Inscripcion;
import com.hydra.pica.plataforma_pica.inscripcion.event.InvitacionRespondida;
import com.hydra.pica.plataforma_pica.inscripcion.event.JugadoresInvitados;
import com.hydra.pica.plataforma_pica.inscripcion.repository.InscripcionRepository;
import com.hydra.pica.plataforma_pica.notificacion.domain.TipoNotificacion;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * La invitación a una nómina (HU-808):
 * <ul>
 * <li>Al invitado ({@link JugadoresInvitados}): quién lo sumó, a qué equipo y torneo, y que tiene que aceptar o
 * rechazar desde la inscripción.</li>
 * <li>Al capitán ({@link InvitacionRespondida}): quién aceptó o rechazó.</li>
 * </ul>
 */
@Component
public class AvisosDeInvitacion {

    private final InscripcionRepository inscripcionRepository;
    private final UsuarioRepository usuarioRepository;
    private final AvisosDePartido avisos;
    private final TransactionTemplate lectura;

    AvisosDeInvitacion(InscripcionRepository inscripcionRepository, UsuarioRepository usuarioRepository,
                       AvisosDePartido avisos, PlatformTransactionManager transacciones) {
        this.inscripcionRepository = inscripcionRepository;
        this.usuarioRepository = usuarioRepository;
        this.avisos = avisos;
        this.lectura = new TransactionTemplate(transacciones);
        this.lectura.setReadOnly(true);
        this.lectura.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void alInvitar(JugadoresInvitados evento) {
        avisos.enviar(lectura.execute(estado -> invitaciones(evento)));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void alResponder(InvitacionRespondida evento) {
        avisos.enviar(lectura.execute(estado -> respuesta(evento)));
    }

    private List<Aviso> invitaciones(JugadoresInvitados evento) {
        Inscripcion inscripcion = inscripcionRepository.findById(evento.inscripcionId()).orElse(null);
        if (inscripcion == null || inscripcion.getEquipo() == null) {
            return List.of();
        }
        String equipo = inscripcion.getEquipo().getNombre();
        String torneo = inscripcion.getTorneo().getNombre();
        String capitan = nombre(inscripcion.getEquipo().getCapitan());
        String titulo = evento.reemplazo()
                ? "Te proponen entrar a " + equipo
                : "Te invitaron a jugar en " + equipo;
        String cuerpo = (evento.reemplazo()
                ? capitan + " te propone entrar al equipo " + equipo + " en lugar de otro jugador"
                : capitan + " te sumó a la nómina del equipo " + equipo)
                + " para el torneo \"" + torneo + "\".\n\nNo jugás hasta que aceptes: entrá a la inscripción para "
                + "aceptar o rechazar.";
        Map<String, Object> datos = datos(inscripcion);
        datos.put("reemplazo", evento.reemplazo());
        List<Aviso> todos = new ArrayList<>();
        for (Long usuarioId : evento.usuarioIds()) {
            todos.add(new Aviso(usuarioId, TipoNotificacion.INVITACION_NOMINA, titulo, cuerpo,
                    "/inscripciones/" + inscripcion.getId(), datos));
        }
        return todos;
    }

    private List<Aviso> respuesta(InvitacionRespondida evento) {
        Inscripcion inscripcion = inscripcionRepository.findById(evento.inscripcionId()).orElse(null);
        Usuario jugador = usuarioRepository.findById(evento.usuarioId()).orElse(null);
        if (inscripcion == null || inscripcion.getEquipo() == null || jugador == null) {
            return List.of();
        }
        String quien = nombre(jugador);
        String equipo = inscripcion.getEquipo().getNombre();
        String titulo = quien + (evento.aceptada() ? " aceptó" : " rechazó") + " jugar en " + equipo;
        String cuerpo;
        if (evento.reemplazo()) {
            cuerpo = evento.aceptada()
                    ? quien + " aceptó el reemplazo: ya figura en la nómina de " + equipo + "."
                    : quien + " rechazó el reemplazo: la nómina de " + equipo + " queda como estaba.";
        } else {
            cuerpo = evento.aceptada()
                    ? quien + " aceptó la invitación a la nómina de " + equipo + "."
                    : quien + " rechazó la invitación y salió de la nómina de " + equipo + ".";
        }
        Map<String, Object> datos = datos(inscripcion);
        datos.put("usuarioId", jugador.getId());
        datos.put("aceptada", evento.aceptada());
        datos.put("reemplazo", evento.reemplazo());
        return List.of(new Aviso(inscripcion.getEquipo().getCapitan().getId(), TipoNotificacion.INVITACION_RESPONDIDA,
                titulo, cuerpo, "/inscripciones/" + inscripcion.getId(), datos));
    }

    private static Map<String, Object> datos(Inscripcion inscripcion) {
        Map<String, Object> datos = new LinkedHashMap<>();
        datos.put("inscripcionId", inscripcion.getId());
        datos.put("torneoId", inscripcion.getTorneo().getId());
        datos.put("equipo", inscripcion.getEquipo().getNombre());
        return datos;
    }

    private static String nombre(Usuario usuario) {
        if (usuario.getPersona() != null && usuario.getPersona().getNombres() != null) {
            return usuario.getPersona().getNombres() + " " + usuario.getPersona().getApellidos();
        }
        return usuario.getUsername();
    }
}
