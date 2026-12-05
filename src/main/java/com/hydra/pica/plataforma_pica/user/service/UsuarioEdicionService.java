package com.hydra.pica.plataforma_pica.user.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import com.hydra.pica.plataforma_pica.common.config.AdminConfig.AdminProperties;
import com.hydra.pica.plataforma_pica.common.error.ApiException;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ConflictoException;
import com.hydra.pica.plataforma_pica.common.error.NoEncontradoException;
import com.hydra.pica.plataforma_pica.common.error.NombreDeConstraint;
import com.hydra.pica.plataforma_pica.common.error.ProhibidoException;
import com.hydra.pica.plataforma_pica.common.security.CurrentUserProvider;
import com.hydra.pica.plataforma_pica.control.domain.Bloqueo;
import com.hydra.pica.plataforma_pica.control.service.BloqueoService;
import com.hydra.pica.plataforma_pica.user.domain.EstadoGeneral;
import com.hydra.pica.plataforma_pica.user.domain.EstadoUsuario;
import com.hydra.pica.plataforma_pica.user.domain.Persona;
import com.hydra.pica.plataforma_pica.user.domain.Usuario;
import com.hydra.pica.plataforma_pica.user.dto.BloqueoDatos;
import com.hydra.pica.plataforma_pica.user.dto.UsuarioDetalle;
import com.hydra.pica.plataforma_pica.user.dto.UsuarioUpdateRequest;
import com.hydra.pica.plataforma_pica.user.event.EmailDeUsuarioCambiado;
import com.hydra.pica.plataforma_pica.user.event.SesionesDeUsuarioInvalidadas;
import com.hydra.pica.plataforma_pica.user.repository.PersonaRepository;
import com.hydra.pica.plataforma_pica.user.repository.UsuarioRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Modificar, dar de baja, reactivar y resetear la contraseña de un usuario desde el ABM (PICA-116).
 * El alta está en {@link UsuarioService} y los roles en {@link UsuarioRolService}.
 *
 * Modificar, dar de baja y resetear no se pueden hacer sobre el Admin del sistema (403
 * USUARIO_PROTEGIDO). Un usuario dado de baja no se ve para esas tres operaciones: da 404, como en
 * los roles; para traerlo de vuelta está {@link #reactivar}.
 *
 * Nadie puede darse de baja, bloquearse ni resetearse la contraseña a sí mismo desde el ABM (403
 * ACCION_SOBRE_SI_MISMO, CE2-1): se quedaría afuera. La clave propia se cambia por PUT /me/password.
 *
 * Modificar y resetear la contraseña piden además tener todos los permisos del usuario que se toca (403
 * SIN_PERMISO): son las dos formas de quedarse con su cuenta, por la clave o por el mail.
 */
@Service
@RequiredArgsConstructor
public class UsuarioEdicionService {

    private final UsuarioRepository usuarioRepository;
    private final PersonaRepository personaRepository;
    private final PasswordEncoder passwordEncoder;
    private final AdminProperties adminProperties;
    private final ApplicationEventPublisher eventos;
    private final CurrentUserProvider currentUserProvider;
    private final BloqueoService bloqueoService;
    private final PermisoService permisoService;
    private final Clock clock;

    /**
     * Reemplaza username, email, descripción y persona. El estado se manda igual que está: bloquear y desbloquear
     * van por {@link #bloquear} y {@link #levantarBloqueo}. Si cambia el email el usuario queda con el mail sin
     * verificar y se publica {@link EmailDeUsuarioCambiado}.
     */
    @Transactional
    public UsuarioDetalle modificar(Long id, UsuarioUpdateRequest request) {
        Usuario usuario = buscarVivo(id);
        exigirNoProtegido(usuario, "modificar");
        exigirSusPermisos(usuario, "modificar");
        // el estado viaja en el PUT, pero bloquear y desbloquear van por /bloqueo: con permiso, motivo y auditoría
        boolean pideBloqueado = request.estado() == UsuarioUpdateRequest.EstadoEditable.BLOQUEADO;
        if (pideBloqueado != (usuario.getEstado() == EstadoUsuario.BLOQUEADO)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CodigoError.BLOQUEO_POR_ENDPOINT_PROPIO,
                    "Para bloquear o desbloquear a " + usuario.getUsername() + " usá /admin/usuarios/{id}/bloqueo");
        }
        // el formulario solo puede mandar ACTIVO o BLOQUEADO: a uno con el mail sin verificar no se lo
        // activa a mano, se activa solo cuando verifica
        if (request.estado() == UsuarioUpdateRequest.EstadoEditable.ACTIVO && !usuario.isEmailVerificado()) {
            throw new ConflictoException(CodigoError.EMAIL_NO_VERIFICADO,
                    "El email de " + usuario.getUsername() + " todavía no fue verificado: no se lo puede pasar a ACTIVO");
        }

        // cambiar solo mayúsculas/minúsculas del propio valor no es un choque: el índice único es sobre lower()
        if (!request.username().equalsIgnoreCase(usuario.getUsername())
                && usuarioRepository.existsByUsernameIncluyendoEliminados(request.username())) {
            throw new ConflictoException(CodigoError.USERNAME_DUPLICADO,
                    "El username " + request.username() + " ya está en uso");
        }
        boolean cambiaEmail = !request.email().equalsIgnoreCase(usuario.getEmail());
        if (cambiaEmail && usuarioRepository.existsByEmailIncluyendoEliminados(request.email())) {
            throw new ConflictoException(CodigoError.EMAIL_DUPLICADO,
                    "El email " + request.email() + " ya está en uso");
        }
        Persona persona = resolverPersona(usuario, request.personaId());

        usuario.setUsername(request.username());
        usuario.setEmail(request.email());
        usuario.setDescripcion(textoONull(request.descripcion()));
        usuario.setPersona(persona);
        if (cambiaEmail) {
            usuario.setEmailVerificado(false);
        }
        usuario.setEstado(estadoResultante(request.estado(), usuario.isEmailVerificado()));

        try {
            // flush acá para que un choque con los índices únicos (dos pedidos a la vez) salte ahora
            usuarioRepository.saveAndFlush(usuario);
        } catch (DataIntegrityViolationException e) {
            throw traducirViolacion(e, request);
        }

        if (cambiaEmail) {
            eventos.publishEvent(new EmailDeUsuarioCambiado(usuario.getId(), usuario.getEmail()));
            // el mail queda sin verificar: el refresh ya no renovaba, pero el access seguía hasta 15 minutos (PICA-546)
            eventos.publishEvent(new SesionesDeUsuarioInvalidadas(usuario.getId()));
        }
        return UsuarioDetalle.desde(usuario, persona, false);
    }

    /**
     * Bloquea con motivo y fecha de fin opcional (HU-703). Con fecha, el login lo levanta solo cuando
     * vence. Un usuario ya bloqueado da 409 USUARIO_YA_BLOQUEADO: para cambiar el motivo o la fecha se
     * levanta y se vuelve a bloquear.
     */
    @Transactional
    public UsuarioDetalle bloquear(Long id, String motivo, Instant hasta) {
        Usuario usuario = buscarVivo(id);
        exigirNoProtegido(usuario, "bloquear");
        exigirQueNoSeaElMismo(usuario, "bloquearte");
        if (usuario.getEstado() == EstadoUsuario.BLOQUEADO) {
            throw new ConflictoException(CodigoError.USUARIO_YA_BLOQUEADO,
                    "El usuario " + usuario.getUsername() + " ya está bloqueado");
        }

        Bloqueo bloqueo = bloqueoService.bloquear(usuario, motivo, hasta);
        usuarioRepository.saveAndFlush(usuario);
        eventos.publishEvent(new SesionesDeUsuarioInvalidadas(usuario.getId()));
        return UsuarioDetalle.desde(usuario, usuario.getPersona(), false, BloqueoDatos.desde(bloqueo));
    }

    /** Levanta el bloqueo. Idempotente: si no estaba bloqueado lo devuelve igual. */
    @Transactional
    public UsuarioDetalle levantarBloqueo(Long id) {
        Usuario usuario = buscarVivo(id);
        if (usuario.getEstado() == EstadoUsuario.BLOQUEADO) {
            bloqueoService.levantar(usuario);
            usuarioRepository.saveAndFlush(usuario);
        }
        return UsuarioDetalle.desde(usuario, usuario.getPersona(), esProtegido(usuario));
    }

    /**
     * Bloquear siempre bloquea. ACTIVO solo llega acá con el mail verificado (si no, ya dio 409), pero
     * si el mismo pedido cambió el email, el usuario queda PENDIENTE_VERIFICACION hasta que verifique el
     * nuevo: lo activa el link del mail (o un reenvío si se perdió).
     */
    private static EstadoUsuario estadoResultante(UsuarioUpdateRequest.EstadoEditable pedido, boolean emailVerificado) {
        if (pedido == UsuarioUpdateRequest.EstadoEditable.BLOQUEADO) {
            return EstadoUsuario.BLOQUEADO;
        }
        return emailVerificado ? EstadoUsuario.ACTIVO : EstadoUsuario.PENDIENTE_VERIFICACION;
    }

    /**
     * Baja lógica. Idempotente: si ya estaba dado de baja no hace nada. Un id que no existe es 404.
     * El Admin del sistema no se da de baja, ni siquiera "otra vez".
     */
    @Transactional
    public void eliminar(Long id) {
        Usuario usuario = usuarioRepository.findByIdIncluyendoEliminados(id).orElseThrow(() -> noExiste(id));
        exigirNoProtegido(usuario, "dar de baja");
        exigirQueNoSeaElMismo(usuario, "darte de baja");
        if (usuario.getEliminadoEn() != null) {
            return;
        }

        usuario.setEliminadoEn(Instant.now(clock));
        usuarioRepository.saveAndFlush(usuario);
        eventos.publishEvent(new SesionesDeUsuarioInvalidadas(usuario.getId()));
    }

    /**
     * Limpia la baja del usuario y también la de su persona (si la tenía). Conserva roles y estado.
     * Si no estaba dado de baja no cambia nada y lo devuelve igual.
     */
    @Transactional
    public UsuarioDetalle reactivar(Long id) {
        Usuario usuario = usuarioRepository.findByIdIncluyendoEliminados(id)
                .orElseThrow(() -> noExiste(id));
        // usuario.getPersona() pasa por el @SQLRestriction de Persona y falla si está dada de baja
        Persona persona = personaRepository.findByUsuarioIdIncluyendoEliminadas(id)
                .orElseThrow(() -> new IllegalStateException("El usuario " + id + " no tiene persona"));

        usuario.setEliminadoEn(null);
        persona.setEliminadoEn(null);
        usuarioRepository.saveAndFlush(usuario);
        personaRepository.saveAndFlush(persona);
        return UsuarioDetalle.desde(usuario, persona, esProtegido(usuario));
    }

    /** La contraseña temporal la define el admin y se la pasa al usuario por fuera. */
    @Transactional
    public void resetearPassword(Long id, String password) {
        Usuario usuario = buscarVivo(id);
        exigirNoProtegido(usuario, "resetear la contraseña de");
        exigirQueNoSeaElMismo(usuario, "resetear tu propia contraseña desde el ABM (usá PUT /me/password)");
        exigirSusPermisos(usuario, "resetear la contraseña de");

        usuario.setPasswordHash(passwordEncoder.encode(password));
        usuarioRepository.saveAndFlush(usuario);
        eventos.publishEvent(new SesionesDeUsuarioInvalidadas(usuario.getId()));
    }

    /** La persona nueva tiene que existir, estar activa y no tener ya otro usuario. */
    private Persona resolverPersona(Usuario usuario, Long personaId) {
        if (usuario.getPersona().getId().equals(personaId)) {
            return usuario.getPersona();
        }
        // findById respeta el @SQLRestriction: una persona eliminada da 404, no 409
        Persona persona = personaRepository.findById(personaId)
                .orElseThrow(() -> new NoEncontradoException(CodigoError.PERSONA_NO_ENCONTRADA,
                        "No existe la persona " + personaId));
        if (persona.getEstado() != EstadoGeneral.ACTIVO) {
            throw new PersonaInactivaException(persona);
        }
        if (usuarioRepository.existsByPersonaIdIncluyendoEliminados(personaId)) {
            throw new ConflictoException(CodigoError.PERSONA_CON_USUARIO,
                    "La persona " + personaId + " ya tiene un usuario");
        }
        return persona;
    }

    /** findById respeta el @SQLRestriction: un usuario dado de baja da 404. */
    private Usuario buscarVivo(Long id) {
        return usuarioRepository.findById(id).orElseThrow(() -> noExiste(id));
    }

    private static NoEncontradoException noExiste(Long id) {
        return new NoEncontradoException(CodigoError.USUARIO_NO_ENCONTRADO, "No existe el usuario " + id);
    }

    private void exigirNoProtegido(Usuario usuario, String accion) {
        if (esProtegido(usuario)) {
            throw new ProhibidoException(CodigoError.USUARIO_PROTEGIDO,
                    "No se puede " + accion + " al usuario " + usuario.getUsername() + ": es el Admin del sistema");
        }
    }

    /** El id de quien hace el pedido sale del {@code sub} del token. */
    private void exigirQueNoSeaElMismo(Usuario usuario, String accion) {
        boolean esElMismo = currentUserProvider.getCurrentUserId()
                .map(usuario.getId()::equals)
                .orElse(false);
        if (esElMismo) {
            throw new ProhibidoException(CodigoError.ACCION_SOBRE_SI_MISMO, "No podés " + accion);
        }
    }

    /**
     * Cambiarle el mail o la clave a alguien es poder entrar como él: sin esto, un Administrador (sin ROL_CREAR,
     * ROL_EDITAR ni ROL_ELIMINAR) se quedaba con la cuenta de un Super Usuario y con sus permisos, la misma
     * escalada que {@link UsuarioRolService#validarQuePuedeAsignar} corta para los roles.
     */
    private void exigirSusPermisos(Usuario usuario, String accion) {
        Set<String> suyos = permisoService.permisosAsignadosDe(usuario.getId());
        if (suyos.isEmpty()) {
            return;
        }
        Set<String> propios = currentUserProvider.getPermisos();
        List<String> ajenos = suyos.stream()
                .filter(permiso -> !propios.contains(permiso))
                .sorted()
                .toList();
        if (!ajenos.isEmpty()) {
            throw new ProhibidoException(CodigoError.SIN_PERMISO, "No podés " + accion + " a " + usuario.getUsername()
                    + ": tiene permisos que vos no tenés")
                    .con("permisos", ajenos);
        }
    }

    private boolean esProtegido(Usuario usuario) {
        return adminProperties.esAdmin(usuario.getUsername());
    }

    private static String textoONull(String valor) {
        return valor == null || valor.isBlank() ? null : valor.strip();
    }

    /** Dos modificaciones simultáneas con el mismo dato: una pierde contra el índice único. */
    private RuntimeException traducirViolacion(DataIntegrityViolationException e, UsuarioUpdateRequest request) {
        String constraint = NombreDeConstraint.de(e);
        if (constraint == null) {
            return e;
        }
        return switch (constraint) {
            case "uq_usuario_username_lower" -> new ConflictoException(CodigoError.USERNAME_DUPLICADO,
                    "El username " + request.username() + " ya está en uso");
            case "uq_usuario_email_lower" -> new ConflictoException(CodigoError.EMAIL_DUPLICADO,
                    "El email " + request.email() + " ya está en uso");
            case "uq_usuario_persona_id" -> new ConflictoException(CodigoError.PERSONA_CON_USUARIO,
                    "La persona " + request.personaId() + " ya tiene un usuario");
            default -> e;
        };
    }
}
