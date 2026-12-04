package com.hydra.pica.plataforma_pica.common.config;

import javax.sql.DataSource;

import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Tareas programadas: confirmar los resultados con el plazo vencido (PICA-242) y cerrar las inscripciones vencidas
 * (PICA-213, que además se apaga sola con {@code app.torneos.cierre-automatico}). Los tests las apagan para que nada
 * cambie la base por su cuenta. También declarar las ausencias al vencer el check-in (HU-309), que se apaga sola con
 * {@code app.partidos.ausencia-automatica}.
 *
 * Cada tarea lleva {@code @SchedulerLock} (PICA-515): con varias réplicas de la API, cada una corre en una sola réplica
 * a la vez. El lock es una fila de la tabla {@code shedlock}, con la hora de la base para que no dependa del reloj de
 * cada réplica. Con una sola réplica no cambia nada: toma el lock y corre como siempre.
 */
@Configuration
@EnableScheduling
@EnableSchedulerLock(defaultLockAtMostFor = "PT10M")
@ConditionalOnProperty(name = "app.partidos.confirmacion-automatica", havingValue = "true", matchIfMissing = true)
public class ProgramacionConfig {

    @Bean
    LockProvider lockProvider(DataSource dataSource) {
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(new JdbcTemplate(dataSource))
                .usingDbTime()
                .build());
    }
}
