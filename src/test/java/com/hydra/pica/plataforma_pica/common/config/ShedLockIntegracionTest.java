package com.hydra.pica.plataforma_pica.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import com.hydra.pica.plataforma_pica.TestcontainersConfiguration;
import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * El lock de las tareas programadas sobre Postgres (PICA-515): dos réplicas que disparan la misma tarea a la vez la
 * corren una sola vez. Sin {@code @Transactional}: el lock se toma y se suelta con commits propios, como en la API.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
class ShedLockIntegracionTest {

    private static final String TAREA = "tarea-de-prueba-shedlock";

    @Autowired private DataSource dataSource;
    @Autowired private JdbcTemplate jdbc;

    @AfterEach
    void limpiar() {
        jdbc.update("DELETE FROM shedlock WHERE name = ?", TAREA);
    }

    @Test
    void dosReplicasALaVezCorrenLaTareaUnaSolaVez() throws InterruptedException {
        LockingTaskExecutor replicaA = new DefaultLockingTaskExecutor(proveedor());
        LockingTaskExecutor replicaB = new DefaultLockingTaskExecutor(proveedor());
        AtomicInteger corridas = new AtomicInteger();
        CountDownLatch largada = new CountDownLatch(1);
        LockConfiguration lock = new LockConfiguration(Instant.now(), TAREA, Duration.ofMinutes(1),
                Duration.ofSeconds(5));

        ExecutorService hilos = Executors.newFixedThreadPool(2);
        for (LockingTaskExecutor replica : new LockingTaskExecutor[] {replicaA, replicaB}) {
            hilos.submit(() -> {
                largada.await();
                replica.executeWithLock((Runnable) corridas::incrementAndGet, lock);
                return null;
            });
        }
        largada.countDown();
        hilos.shutdown();
        assertThat(hilos.awaitTermination(30, TimeUnit.SECONDS)).isTrue();

        assertThat(corridas.get()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM shedlock WHERE name = ?", Integer.class, TAREA))
                .isEqualTo(1);
    }

    @Test
    void conElLockVencidoOtraReplicaLaVuelveACorrer() {
        LockProvider proveedor = proveedor();
        AtomicInteger corridas = new AtomicInteger();
        LockingTaskExecutor replica = new DefaultLockingTaskExecutor(proveedor);

        replica.executeWithLock((Runnable) corridas::incrementAndGet,
                new LockConfiguration(Instant.now(), TAREA, Duration.ofMinutes(1), Duration.ZERO));
        replica.executeWithLock((Runnable) corridas::incrementAndGet,
                new LockConfiguration(Instant.now(), TAREA, Duration.ofMinutes(1), Duration.ZERO));

        assertThat(corridas.get()).as("sin lockAtLeastFor, al soltarlo queda libre").isEqualTo(2);
    }

    /** El mismo que arma ProgramacionConfig: cada réplica tiene el suyo sobre la misma base. */
    private LockProvider proveedor() {
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(new JdbcTemplate(dataSource))
                .usingDbTime()
                .build());
    }
}
