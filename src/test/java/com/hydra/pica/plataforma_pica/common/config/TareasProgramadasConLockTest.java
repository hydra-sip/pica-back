package com.hydra.pica.plataforma_pica.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.ReflectionUtils;

/**
 * Las tareas programadas con varias réplicas (PICA-515): cada una lleva su lock, y el lock de verdad frena la tarea
 * aunque el método no sea público, que es como están escritas.
 */
class TareasProgramadasConLockTest {

    @Test
    void cadaTareaProgramadaTieneSuLockConUnNombreUnico() throws ClassNotFoundException {
        List<String> sinLock = new ArrayList<>();
        List<String> nombres = new ArrayList<>();
        for (Method tarea : tareasProgramadas()) {
            SchedulerLock lock = tarea.getAnnotation(SchedulerLock.class);
            if (lock == null) {
                sinLock.add(tarea.getDeclaringClass().getSimpleName() + "." + tarea.getName());
            } else {
                nombres.add(lock.name());
            }
        }

        assertThat(sinLock).as("tareas @Scheduled sin @SchedulerLock").isEmpty();
        assertThat(nombres).hasSize(11).doesNotHaveDuplicates().allSatisfy(n -> assertThat(n).isNotBlank());
    }

    @Test
    void sinElLockLaTareaNoCorreAunqueSeaPackagePrivate() {
        new ApplicationContextRunner()
                .withUserConfiguration(ConLockOcupado.class)
                .run(contexto -> {
                    TareaDePrueba tarea = contexto.getBean(TareaDePrueba.class);
                    correrComoElScheduler(tarea);
                    assertThat(tarea.corridas()).isZero();
                });
    }

    @Test
    void conElLockLaTareaCorre() {
        new ApplicationContextRunner()
                .withUserConfiguration(ConLockLibre.class)
                .run(contexto -> {
                    TareaDePrueba tarea = contexto.getBean(TareaDePrueba.class);
                    correrComoElScheduler(tarea);
                    assertThat(tarea.corridas()).isEqualTo(1);
                });
    }

    /** Como ScheduledAnnotationBeanPostProcessor: el método del proxy, invocado por reflexión. */
    private static void correrComoElScheduler(TareaDePrueba bean) throws Exception {
        assertThat(AopUtils.isAopProxy(bean)).as("el bean de la tarea tiene que ser un proxy").isTrue();
        Method metodo = AopUtils.selectInvocableMethod(TareaDePrueba.class.getDeclaredMethod("programada"),
                bean.getClass());
        ReflectionUtils.makeAccessible(metodo);
        metodo.invoke(bean);
    }

    private static List<Method> tareasProgramadas() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider escaner = new ClassPathScanningCandidateComponentProvider(false);
        escaner.addIncludeFilter(new AnnotationTypeFilter(Component.class));
        List<Method> tareas = new ArrayList<>();
        for (BeanDefinition definicion : escaner.findCandidateComponents("com.hydra.pica.plataforma_pica")) {
            for (Method metodo : Class.forName(definicion.getBeanClassName()).getDeclaredMethods()) {
                if (metodo.isAnnotationPresent(Scheduled.class)) {
                    tareas.add(metodo);
                }
            }
        }
        return tareas;
    }

    static class TareaDePrueba {

        private final AtomicInteger corridas = new AtomicInteger();

        /** Por método y no por campo: el bean es un proxy de CGLIB, que tiene sus propios campos vacíos. */
        int corridas() {
            return corridas.get();
        }

        @SchedulerLock(name = "tarea-de-prueba", lockAtLeastFor = "PT5S")
        void programada() {
            corridas.incrementAndGet();
        }
    }

    @Configuration
    @EnableSchedulerLock(defaultLockAtMostFor = "PT1M")
    static class ConLockOcupado {

        @Bean
        LockProvider lockProvider() {
            return configuracion -> Optional.empty();   // otra réplica lo tiene
        }

        @Bean
        TareaDePrueba tareaDePrueba() {
            return new TareaDePrueba();
        }
    }

    @Configuration
    @EnableSchedulerLock(defaultLockAtMostFor = "PT1M")
    static class ConLockLibre {

        @Bean
        LockProvider lockProvider() {
            return (LockConfiguration configuracion) -> Optional.of(new SimpleLock() {
                @Override
                public void unlock() {
                    // nada que soltar
                }
            });
        }

        @Bean
        TareaDePrueba tareaDePrueba() {
            return new TareaDePrueba();
        }
    }
}
