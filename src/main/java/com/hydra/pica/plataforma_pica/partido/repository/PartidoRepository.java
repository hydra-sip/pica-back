package com.hydra.pica.plataforma_pica.partido.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido;
import com.hydra.pica.plataforma_pica.partido.domain.FasePartido;
import com.hydra.pica.plataforma_pica.partido.domain.Partido;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PartidoRepository extends JpaRepository<Partido, Long> {

    /** Cuántos partidos esperan un laudo en cada uno de esos torneos (PICA-491); los que no tienen, no vienen. */
    @Query("""
            select p.torneo.id as torneoId, count(p) as cantidad from Partido p
            where p.estado = com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido.OBJETADO
              and p.torneo.id in :torneos
            group by p.torneo.id""")
    List<ObjetadosDelTorneo> objetados(@Param("torneos") Collection<Long> torneos);

    interface ObjetadosDelTorneo {
        Long getTorneoId();

        long getCantidad();
    }

    /** Si tiene algún partido del torneo asignado, jugado o no: la FK no deja quitarlo (PICA-237). */
    boolean existsByTorneoIdAndArbitroId(Long torneoId, Long arbitroId);

    /** El bracket (la llave, sin los partidos de grupos), con el árbitro y la cancha, por ronda y posición. */
    @Query("select p from Partido p join fetch p.arbitro a left join fetch a.persona left join fetch p.cancha "
            + "where p.torneo.id = :torneoId "
            + "and p.fase = com.hydra.pica.plataforma_pica.partido.domain.FasePartido.ELIMINACION "
            + "order by p.ronda, p.posicion")
    List<Partido> delTorneo(@Param("torneoId") Long torneoId);

    /** Los de una fase de un grupo (CR-02), con el árbitro y la cancha, por fecha y posición. */
    @Query("select p from Partido p join fetch p.arbitro a left join fetch a.persona left join fetch p.cancha "
            + "where p.grupo.id = :grupoId and p.fase = :fase order by p.ronda, p.posicion")
    List<Partido> delGrupo(@Param("grupoId") Long grupoId, @Param("fase") FasePartido fase);

    /** Los de grupos y desempates del torneo (CR-02), por grupo, fecha y posición. */
    @Query("select p from Partido p join fetch p.grupo g join fetch p.arbitro a left join fetch a.persona "
            + "left join fetch p.cancha where p.torneo.id = :torneoId "
            + "and p.fase <> com.hydra.pica.plataforma_pica.partido.domain.FasePartido.ELIMINACION "
            + "order by g.letra, p.fase, p.ronda, p.posicion")
    List<Partido> deLosGrupos(@Param("torneoId") Long torneoId);

    /** Para cargar el resultado y aceptarlo: uno a la vez por partido. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Partido p where p.id = :id")
    Optional<Partido> buscarBloqueado(@Param("id") Long id);

    /** Donde sigue el ganador: el partido de la llave de la ronda siguiente que le toca. */
    @Query("select p from Partido p where p.torneo.id = :torneoId "
            + "and p.fase = com.hydra.pica.plataforma_pica.partido.domain.FasePartido.ELIMINACION "
            + "and p.ronda = :ronda and p.posicion = :posicion")
    Optional<Partido> findByTorneoIdAndRondaAndPosicion(@Param("torneoId") Long torneoId, @Param("ronda") int ronda,
                                                        @Param("posicion") int posicion);

    /** Los que tienen un resultado cargado que nadie objetó y cuyo plazo ya venció: se confirman solos. */
    @Query("""
            select p.id from Partido p
            where p.estado = com.hydra.pica.plataforma_pica.partido.domain.EstadoPartido.RESULTADO_CARGADO
              and p.objecionVenceEn <= :ahora
            order by p.objecionVenceEn""")
    List<Long> conPlazoVencido(@Param("ahora") Instant ahora);

    /**
     * Los que pueden tener una ausencia (HU-309): PROGRAMADO o CHECK_IN, con fecha y con los dos lados, de un torneo
     * EN_CURSO con el check-in configurado, cuya ventana cerró antes de {@code limite} (ahora menos la tolerancia).
     */
    @Query(value = """
            select p.id from partido p join torneo t on t.id = p.torneo_id
            where t.estado = 'EN_CURSO' and t.checkin_min_antes is not null
              and p.estado in ('PROGRAMADO', 'CHECK_IN') and p.fecha_programada is not null
              and (select count(*) from juega j where j.partido_id = p.id) = 2
              and p.fecha_programada - (t.checkin_min_antes - t.checkin_duracion_min) * interval '1 minute' < :limite
            order by p.fecha_programada, p.id""", nativeQuery = true)
    List<Long> conVentanaVencida(@Param("limite") Instant limite);

    /**
     * Los partidos de torneos en curso con webhook de Discord cuya ventana de check-in está abierta y todavía no se
     * avisó (PICA-371): la marca guarda la apertura avisada, así que un partido reprogramado vuelve a salir. Aunque haya
     * abierto hace rato (un partido programado con la ventana ya abierta, PICA-501): mientras está abierta, sirve.
     * Sin tolerancia: el aviso es de cuándo abre, no de cuándo se acepta el check-in.
     */
    @Query(value = """
            select p.id from partido p join torneo t on t.id = p.torneo_id
            where t.estado = 'EN_CURSO' and t.discord_webhook is not null and t.checkin_min_antes is not null
              and p.estado in ('PROGRAMADO', 'CHECK_IN') and p.fecha_programada is not null
              and (select count(*) from juega j where j.partido_id = p.id) = 2
              and p.fecha_programada - t.checkin_min_antes * interval '1 minute' <= :ahora
              and p.fecha_programada - (t.checkin_min_antes - t.checkin_duracion_min) * interval '1 minute' > :ahora
              and p.checkin_avisado_para is distinct from p.fecha_programada - t.checkin_min_antes * interval '1 minute'
            order by p.fecha_programada, p.id""", nativeQuery = true)
    List<Long> conCheckinPorAvisar(@Param("ahora") Instant ahora);

    /**
     * Como {@link #conCheckinPorAvisar} pero para notificar a los dos lados (HU-808): en todos los torneos en curso con
     * check-in, tengan o no Discord, y con su propia marca ({@code checkin_notificado_para}).
     */
    @Query(value = """
            select p.id from partido p join torneo t on t.id = p.torneo_id
            where t.estado = 'EN_CURSO' and t.checkin_min_antes is not null
              and p.estado in ('PROGRAMADO', 'CHECK_IN') and p.fecha_programada is not null
              and (select count(*) from juega j where j.partido_id = p.id) = 2
              and p.fecha_programada - t.checkin_min_antes * interval '1 minute' <= :ahora
              and p.fecha_programada - (t.checkin_min_antes - t.checkin_duracion_min) * interval '1 minute' > :ahora
              and p.checkin_notificado_para is distinct from p.fecha_programada - t.checkin_min_antes * interval '1 minute'
            order by p.fecha_programada, p.id""", nativeQuery = true)
    List<Long> conCheckinPorNotificar(@Param("ahora") Instant ahora);

    /** Cuántas rondas tiene el bracket (la llave): con eso se nombra cada una ("Final", "Semifinal"...). */
    @Query("select coalesce(max(p.ronda), 0) from Partido p where p.torneo.id = :torneoId "
            + "and p.fase = com.hydra.pica.plataforma_pica.partido.domain.FasePartido.ELIMINACION")
    int rondasDelTorneo(@Param("torneoId") Long torneoId);

    /** {@link #rondasDelTorneo} de varios torneos en una consulta: [torneoId, rondas]; sin llave, no vienen. */
    @Query("select p.torneo.id, max(p.ronda) from Partido p where p.torneo.id in :torneoIds "
            + "and p.fase = com.hydra.pica.plataforma_pica.partido.domain.FasePartido.ELIMINACION group by p.torneo.id")
    List<Object[]> rondasDeLosTorneos(@Param("torneoIds") Collection<Long> torneoIds);

    /**
     * Los partidos sin cerrar del torneo en los que juega el usuario, como jugador inscripto o como integrante del
     * equipo inscripto, de la primera ronda a la última.
     */
    @Query("""
            select p from Partido p
            where p.torneo.id = :torneoId and p.estado not in :cerrados
              and exists (select j from Juega j join j.inscripcion i
                          where j.partido = p
                            and (i.usuario.id = :usuarioId
                                 or exists (select ue from UsuarioEquipo ue
                                            where ue.equipo = i.equipo and ue.usuario.id = :usuarioId
                                              and ue.eliminadoEn is null)))
            order by p.ronda, p.posicion""")
    List<Partido> abiertosDe(@Param("torneoId") Long torneoId, @Param("usuarioId") Long usuarioId,
                             @Param("cerrados") Collection<EstadoPartido> cerrados);

    /**
     * Si algún partido del torneo ya tuvo algo que no se puede borrar con la llave: un resultado, un check-in, una
     * ausencia (WALKOVER), evidencia, una objeción, una sanción, fair play o quiénes jugaron. Los pronósticos no
     * cuentan: se borran con la llave. Sin esto, regenerar o descartar chocaba con las FK y daba 500 (PICA-538).
     */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM partido p
                           WHERE p.torneo_id = :torneoId
                             AND (p.estado = 'WALKOVER' OR p.resultado_cargado_por IS NOT NULL))
                OR EXISTS (SELECT 1 FROM juega j JOIN partido p ON p.id = j.partido_id
                           WHERE p.torneo_id = :torneoId AND (j.puntaje IS NOT NULL OR j.checkin_en IS NOT NULL))
                OR EXISTS (SELECT 1 FROM evidencia e JOIN partido p ON p.id = e.partido_id WHERE p.torneo_id = :torneoId)
                OR EXISTS (SELECT 1 FROM objecion o JOIN partido p ON p.id = o.partido_id WHERE p.torneo_id = :torneoId)
                OR EXISTS (SELECT 1 FROM sancion s JOIN partido p ON p.id = s.partido_id WHERE p.torneo_id = :torneoId)
                OR EXISTS (SELECT 1 FROM fair_play_evento f JOIN partido p ON p.id = f.partido_id
                           WHERE p.torneo_id = :torneoId)
                OR EXISTS (SELECT 1 FROM usuario_equipo_partido u JOIN partido p ON p.id = u.partido_id
                           WHERE p.torneo_id = :torneoId)
            """, nativeQuery = true)
    boolean conActividad(@Param("torneoId") Long torneoId);

    /** Para regenerar el bracket; antes hay que borrar los lados ({@link JuegaRepository#borrarDelTorneo}). */
    @Modifying(flushAutomatically = true)
    @Query("delete from Partido p where p.torneo.id = :torneoId")
    void borrarDelTorneo(@Param("torneoId") Long torneoId);

    /** Partidos de torneos visibles para pronósticos, con el grupo para nombrar la ronda (PICA-552). */
    @Query("""
            select p from Partido p join fetch p.torneo t left join fetch p.grupo
            where t.eliminadoEn is null and t.estado != com.hydra.pica.plataforma_pica.torneo.domain.EstadoTorneo.BORRADOR
              and (:torneoId is null or t.id = :torneoId)
            order by t.id, p.ronda, p.posicion""")
    List<Partido> paraPronosticos(@Param("torneoId") Long torneoId);
}
