package com.hydra.pica.plataforma_pica.user.domain;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

import com.hydra.pica.plataforma_pica.common.domain.AuditableEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.SQLRestriction;

/**
 * Baja lógica con {@code eliminadoEn}. Un filtro siempre activo esconde a los dados de baja en las consultas y al
 * buscar por id (no entran, no aparecen en listados ni búsquedas), pero no al seguir una relación: lo que ya hicieron
 * (inscripciones, partidos, pronósticos, compras) sigue mostrándolos (PICA-503). Con {@code @SQLRestriction} la
 * relación quedaba en null y la llave o los grupos de un torneo donde habían jugado daban 500.
 */
@Entity
@Table(name = "usuario")
@FilterDef(name = Usuario.SOLO_VIVOS, defaultCondition = "eliminado_en IS NULL", autoEnabled = true,
        applyToLoadByKey = false)
@Filter(name = Usuario.SOLO_VIVOS)
@Getter
@Setter
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class Usuario extends AuditableEntity {

    public static final String SOLO_VIVOS = "usuarioVivo";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false)
    @EqualsAndHashCode.Include
    @Setter(AccessLevel.NONE)
    private Long id;

    @Column(name = "username", length = 50, nullable = false)
    private String username;

    @Column(name = "email", length = 255, nullable = false)
    private String email;

    @Column(name = "password_hash", length = 255)
    private String passwordHash;

    @Column(name = "google_sub", length = 255)
    private String googleSub;

    @Column(name = "token_verificacion_hash", length = 64)
    private String tokenVerificacionHash;

    @Column(name = "token_verificacion_expira_en")
    private Instant tokenVerificacionExpiraEn;

    @Column(name = "descripcion", columnDefinition = "TEXT")
    private String descripcion;

    @Enumerated(EnumType.STRING)
    @Column(name = "estado", length = 30, nullable = false)
    private EstadoUsuario estado;

    @Column(name = "email_verificado", nullable = false)
    private boolean emailVerificado;

    // Solo lectura: la sube UsuarioRepository.incrementarVersionSesion. Si Hibernate la escribiera,
    // un save posterior del mismo usuario pisaría el incremento con el valor viejo.
    @Column(name = "version_sesion", nullable = false, insertable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    private int versionSesion;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "persona_id", nullable = false)
    private Persona persona;

    // Solo asignaciones a roles vivos. Un rol dado de baja conserva sus asignaciones (para que al
    // reactivarlo sus usuarios lo recuperen), pero su @SQLRestriction lo esconde: sin esto,
    // usuarioRol.getRol() de esas asignaciones tira EntityNotFoundException.
    @OneToMany(mappedBy = "usuario", fetch = FetchType.LAZY)
    @SQLRestriction("rol_id IN (SELECT r.id FROM rol r WHERE r.eliminado_en IS NULL)")
    private Set<UsuarioRol> roles = new HashSet<>();

    @Column(name = "eliminado_en")
    private Instant eliminadoEn;

    /**
     * Identidad verificada para arbitrar torneos con dinero (HU-604): el email verificado y el documento (tipo y
     * número) y la fecha de nacimiento cargados en su persona.
     */
    public boolean identidadVerificada() {
        return emailVerificado && persona != null && persona.getTipoDoc() != null && persona.getNroDoc() != null
                && !persona.getNroDoc().isBlank() && persona.getFechaNacimiento() != null;
    }

    @Override
    public String toString() {
        return "Usuario{"
                + "id=" + id
                + ", username='" + username + '\''
                + ", email='" + email + '\''
                + ", tokenVerificacionExpiraEn=" + tokenVerificacionExpiraEn
                + ", descripcion='" + descripcion + '\''
                + ", estado=" + estado
                + ", emailVerificado=" + emailVerificado
                + ", eliminadoEn=" + eliminadoEn
                + '}';
    }
}
