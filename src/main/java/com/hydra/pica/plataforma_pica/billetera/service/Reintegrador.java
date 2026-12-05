package com.hydra.pica.plataforma_pica.billetera.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import java.util.function.Consumer;

import com.hydra.pica.plataforma_pica.billetera.domain.Billetera;
import com.hydra.pica.plataforma_pica.billetera.domain.Custodia;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoCustodia;
import com.hydra.pica.plataforma_pica.billetera.domain.EstadoMovimiento;
import com.hydra.pica.plataforma_pica.billetera.domain.Movimiento;
import com.hydra.pica.plataforma_pica.billetera.domain.TipoMovimiento;
import com.hydra.pica.plataforma_pica.billetera.repository.BilleteraRepository;
import com.hydra.pica.plataforma_pica.billetera.repository.CustodiaRepository;
import com.hydra.pica.plataforma_pica.billetera.repository.MovimientoRepository;
import com.hydra.pica.plataforma_pica.billetera.service.Acreditador.Evento;
import com.hydra.pica.plataforma_pica.common.error.CodigoError;
import com.hydra.pica.plataforma_pica.common.error.ConflictoException;
import com.hydra.pica.plataforma_pica.control.domain.AccionAuditoria;
import com.hydra.pica.plataforma_pica.control.domain.EntidadAuditoria;
import com.hydra.pica.plataforma_pica.control.service.AuditoriaService;
import com.hydra.pica.plataforma_pica.rifa.domain.RepartoRifa;
import com.hydra.pica.plataforma_pica.rifa.domain.Rifa;
import com.hydra.pica.plataforma_pica.rifa.repository.RifaRepository;
import com.hydra.pica.plataforma_pica.torneo.repository.TorneoRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Los reintegros. El de un inscripto que rechaza la reprogramación del torneo (CR-01-3) va aparte, en
 * {@link #reintegrarInscripcion}. El de un torneo cancelado (HU-605): a cada billetera que pagó con saldo le devuelve lo que pagó, del retenido
 * al disponible, y libera la custodia como REINTEGRADA. No es una ganancia: no suma a la ganancia acumulada.
 * <p>
 * Con una retención aprobada por soporte, a cada billetera se le descuenta su parte de los gastos, proporcional a lo que
 * pagó de inscripción (los gastos administrativos vuelven enteros), y el organizador cobra los gastos como una
 * liquidación. Antes de pagar controla que lo devuelto más lo retenido sume lo que hay en custodia; si no da, no paga
 * nada.
 */
@Component
@RequiredArgsConstructor
public class Reintegrador {

    private static final BigDecimal CENTAVO = new BigDecimal("0.01");

    private final CustodiaRepository custodiaRepository;
    private final CustodiaService custodiaService;
    private final MovimientoRepository movimientoRepository;
    private final BilleteraRepository billeteraRepository;
    private final TorneoRepository torneoRepository;
    private final RifaRepository rifaRepository;
    private final AuditoriaService auditoriaService;
    private final Acreditador acreditador;

    /** Los gastos que soporte aprobó y el organizador que los cobra. */
    public record Retencion(Long organizadorId, BigDecimal gastos) {
    }

    /** Un destinatario del reintegro de una rifa cancelada por fraude (HU-707). */
    public record DestinatarioReintegro(Long usuarioId, Long billeteraId, BigDecimal monto) {
    }

    /** Resultado del reintegro completo de una rifa (HU-707). */
    public record ReintegroRifa(BigDecimal totalDevuelto, List<DestinatarioReintegro> destinatarios) {
    }

    /** Reintegra todo lo retenido de un torneo ya CANCELADO. @return lo que devolvió */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal reintegrarTorneo(Long torneoId, String nombre) {
        return reintegrarTorneo(torneoId, nombre, null);
    }

    /**
     * Reintegra lo retenido de una rifa ya CANCELADA (HU-707): devuelve el 100 % pagado (números + comisión) del
     * retenido al disponible en cada billetera que pagó con saldo y libera la custodia como {@code REINTEGRADA}.
     *
     * @return monto total devuelto y destinatarios acreditados
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ReintegroRifa reintegrarRifa(Long rifaId, String titulo) {
        Optional<Custodia> custodia = custodiaRepository.findParaLiberarPorRifaId(rifaId);
        if (custodia.isEmpty()) {
            return new ReintegroRifa(BigDecimal.ZERO, List.of());
        }
        if (custodia.get().getEstado() != EstadoCustodia.RETENIDA) {
            throw new ConflictoException(CodigoError.CUSTODIA_LIBERADA,
                    "La custodia de la rifa " + rifaId + " ya está " + custodia.get().getEstado())
                    .con("estado", custodia.get().getEstado());
        }
        Long custodiaId = custodia.get().getId();
        BigDecimal retenido = LiquidacionService.retenido(movimientoRepository, custodiaId).total();
        List<Pago> pagos = pagos(custodiaId);
        BigDecimal devuelto = pagos.stream().map(Pago::devuelto).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (devuelto.compareTo(retenido) != 0) {
            throw new IllegalStateException("El reintegro de la rifa " + rifaId + " devuelve " + devuelto
                    + ", pero la custodia retiene " + retenido + ": no se pagó nada");
        }

        custodiaService.liberarRifa(rifaId); // saca lo pagado del retenido y deja la sesión vacía
        String descripcion = "Reintegro por fraude confirmado en la rifa " + titulo;
        List<DestinatarioReintegro> destinatarios = new ArrayList<>(pagos.size());
        for (Pago pago : pagos) {
            destinatarios.add(acreditarReintegro(
                    pago,
                    m -> m.setRifa(rifaRepository.getReferenceById(rifaId)),
                    "reint-r" + rifaId + "-b" + pago.billeteraId,
                    descripcion,
                    EntidadAuditoria.RIFA,
                    rifaId.toString(),
                    null));
        }
        return new ReintegroRifa(devuelto, destinatarios);
    }

    /**
     * Lo que una rifa liquidada aporta al pozo de un torneo que se canceló (PICA-545): no hay ganadores del torneo que
     * lo cobren, así que vuelve a los compradores, a cada uno en proporción a lo que pagó por sus números (hacia abajo
     * al centavo; los centavos que sobran, de a uno a las primeras billeteras). Libera la custodia de la rifa, que
     * guardaba el aporte desde la liquidación. Sin custodia retenida (ya se pagó o se devolvió), no hace nada.
     *
     * @return lo que devolvió
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal reintegrarAporteDeLaRifa(Long rifaId) {
        Optional<Custodia> custodia = custodiaRepository.findParaLiberarPorRifaId(rifaId);
        if (custodia.isEmpty() || custodia.get().getEstado() != EstadoCustodia.RETENIDA) {
            return BigDecimal.ZERO;
        }
        Rifa rifa = rifaRepository.findByIdAndEliminadoEnIsNull(rifaId).orElseThrow();
        Long custodiaId = custodia.get().getId();
        BigDecimal aporte = RepartoRifa.deLoRecaudado(
                LiquidacionService.retenido(movimientoRepository, custodiaId).vendido(), rifa.getPctDestinadoTorneo())
                .alPozoTorneo();
        List<Pago> pagos = pagos(custodiaId);
        repartirAporte(pagos, aporte);
        String titulo = rifa.getTitulo();
        String torneo = rifa.getTorneo().getNombre();

        custodiaService.liberarRifa(rifaId); // saca lo pagado del retenido y deja la sesión vacía
        BigDecimal devuelto = BigDecimal.ZERO;
        for (Pago pago : pagos) {
            if (pago.devuelto().signum() > 0) {
                devuelto = devuelto.add(acreditarReintegro(
                        pago,
                        m -> m.setRifa(rifaRepository.getReferenceById(rifaId)),
                        "reint-r" + rifaId + "-b" + pago.billeteraId + "-aporte",
                        "Reintegro de lo que la rifa " + titulo + " aportaba al torneo " + torneo
                                + ", que se canceló",
                        EntidadAuditoria.RIFA,
                        rifaId.toString(),
                        null).monto());
            }
        }
        return devuelto;
    }

    /** A cada uno le toca la parte del aporte que pagó en números; {@code devuelto()} queda en esa parte. */
    private static void repartirAporte(List<Pago> pagos, BigDecimal aporte) {
        BigDecimal vendido = pagos.stream().map(p -> p.numeros).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal repartido = BigDecimal.ZERO;
        for (Pago pago : pagos) {
            BigDecimal parte = vendido.signum() == 0 ? BigDecimal.ZERO
                    : aporte.multiply(pago.numeros).divide(vendido, 2, RoundingMode.DOWN);
            pago.descuento = pago.total.subtract(parte);
            repartido = repartido.add(parte);
        }
        BigDecimal sobra = aporte.subtract(repartido);
        for (int i = 0; sobra.signum() > 0; i = (i + 1) % pagos.size()) {
            Pago pago = pagos.get(i);
            if (pago.numeros.signum() > 0) {
                pago.descuento = pago.descuento.subtract(CENTAVO);
                sobra = sobra.subtract(CENTAVO);
            }
        }
    }

    /**
     * Reintegra lo retenido de un torneo ya CANCELADO, descontando la retención si la hay.
     *
     * @return lo que devolvió a las billeteras de quienes pagaron
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal reintegrarTorneo(Long torneoId, String nombre, Retencion retencion) {
        BigDecimal gastos = retencion == null ? BigDecimal.ZERO : retencion.gastos();
        Optional<Custodia> custodia = custodiaRepository.findParaLiberarPorTorneoId(torneoId);
        if (custodia.isEmpty()) {
            if (gastos.signum() > 0) {
                throw new IllegalStateException("El torneo " + torneoId + " no tiene custodia de donde retener gastos");
            }
            return BigDecimal.ZERO;
        }
        Long custodiaId = custodia.get().getId();
        BigDecimal retenido = LiquidacionService.retenido(movimientoRepository, custodiaId).total();
        List<Pago> pagos = pagos(custodiaId);
        repartir(pagos, gastos);
        BigDecimal devuelto = pagos.stream().map(Pago::devuelto).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (devuelto.add(gastos).compareTo(retenido) != 0) {
            throw new IllegalStateException("El reintegro del torneo " + torneoId + " devuelve " + devuelto
                    + " y retiene " + gastos + ", pero la custodia retiene " + retenido + ": no se pagó nada");
        }

        custodiaService.liberarTorneo(torneoId); // saca lo pagado del retenido y deja la sesión vacía
        for (Pago pago : pagos) {
            String descripcion = "Reintegro por la cancelación del torneo " + nombre;
            if (pago.descuento.signum() > 0) {
                descripcion += ": se retuvieron " + pesos(pago.descuento) + " de gastos";
            }
            acreditarReintegro(
                    pago,
                    m -> m.setTorneo(torneoRepository.getReferenceById(torneoId)),
                    "reint-t" + torneoId + "-b" + pago.billeteraId,
                    descripcion,
                    EntidadAuditoria.TORNEO,
                    torneoId.toString(),
                    pago.descuento);
        }
        if (gastos.signum() > 0) {
            acreditador.acreditar(Evento.torneo(torneoId), List.of(new Acreditacion(Acreditacion.Rol.ORGANIZADOR,
                    retencion.organizadorId(), gastos, null, null, "canc-t" + torneoId + "-organizador",
                    "Gastos aprobados de la cancelación del torneo " + nombre)));
        }
        return devuelto;
    }

    /**
     * Devuelve la inscripción de alguien que se baja de un torneo que sigue (CR-01-3, rechazo de una reprogramación).
     * El pago de la inscripción queda REVERTIDO (ya no cuenta en la custodia, ni para la liquidación ni para una
     * cancelación) y vuelve del retenido al disponible de quien pagó con un REINTEGRO; los gastos administrativos no se
     * devuelven y siguen en la custodia. Un pago simulado no tocó la billetera: solo se revierte. La custodia se bloquea
     * como para liberarla: si ya se liberó, 409 CUSTODIA_LIBERADA.
     *
     * @param referencia la del reintegro: es única, así un reintento no devuelve dos veces
     * @return lo que volvió a la billetera; 0 si no había pago (un torneo gratis)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal reintegrarInscripcion(Long torneoId, Long inscripcionId, String referencia, String descripcion) {
        Optional<Movimiento> encontrado = movimientoRepository.pagosDeLaInscripcion(inscripcionId).stream()
                .filter(m -> m.getTipo() == TipoMovimiento.INSCRIPCION && m.getEstado() == EstadoMovimiento.CONFIRMADO)
                .findFirst();
        if (encontrado.isEmpty()) {
            return BigDecimal.ZERO;
        }
        Movimiento pago = encontrado.get();
        if (pago.getCustodia() != null) {
            EstadoCustodia estado = custodiaRepository.findParaLiberarPorTorneoId(torneoId).orElseThrow().getEstado();
            if (estado != EstadoCustodia.RETENIDA) {
                throw new ConflictoException(CodigoError.CUSTODIA_LIBERADA,
                        "La custodia del torneo " + torneoId + " ya está " + estado + ": la inscripción no se devuelve")
                        .con("estado", estado);
            }
        }
        pago.setEstado(EstadoMovimiento.REVERTIDO);
        movimientoRepository.save(pago);
        if (!pago.getReferenciaExterna().startsWith("pago-")) {
            return BigDecimal.ZERO;
        }

        Billetera billetera = billeteraRepository.findConBloqueoPorId(pago.getBilletera().getId()).orElseThrow();
        BigDecimal monto = pago.getMonto();
        billetera.setSaldoRetenido(billetera.getSaldoRetenido().subtract(monto));
        billetera.setSaldoDisponible(billetera.getSaldoDisponible().add(monto));
        billeteraRepository.save(billetera);

        Movimiento reintegro = new Movimiento();
        reintegro.setBilletera(billetera);
        reintegro.setTorneo(torneoRepository.getReferenceById(torneoId));
        reintegro.setInscripcion(pago.getInscripcion());
        reintegro.setTipo(TipoMovimiento.REINTEGRO);
        reintegro.setMonto(monto);
        reintegro.setMoneda(billetera.getMoneda());
        reintegro.setSaldoResultante(billetera.getSaldoDisponible());
        reintegro.setEstado(EstadoMovimiento.CONFIRMADO);
        reintegro.setReferenciaExterna(referencia);
        reintegro.setDescripcion(Movimiento.truncarDescripcion(descripcion));
        reintegro = movimientoRepository.save(reintegro);

        Map<String, Object> detalle = new LinkedHashMap<>();
        detalle.put("movimientoId", reintegro.getId());
        detalle.put("pagoRevertidoId", pago.getId());
        detalle.put("inscripcionId", inscripcionId);
        detalle.put("billeteraId", billetera.getId());
        detalle.put("monto", monto);
        if (billetera.getUsuario() != null) {
            detalle.put("usuarioId", billetera.getUsuario().getId());
        }
        auditoriaService.registrar(null, AccionAuditoria.REINTEGRO, EntidadAuditoria.TORNEO, torneoId.toString(),
                detalle);
        return monto;
    }

    /** Lo que pagó cada billetera, en orden de billetera: el total y la parte que fue inscripción o números de rifa. */
    private List<Pago> pagos(Long custodiaId) {
        Map<Long, Pago> porBilletera = new LinkedHashMap<>();
        for (Object[] fila : movimientoRepository.pagosConSaldoPorBilletera(custodiaId)) {
            Pago pago = porBilletera.computeIfAbsent((Long) fila[0], Pago::new);
            BigDecimal suma = (BigDecimal) fila[2];
            pago.total = pago.total.add(suma);
            if (fila[1] == TipoMovimiento.INSCRIPCION) {
                pago.inscripcion = pago.inscripcion.add(suma);
            } else if (fila[1] == TipoMovimiento.COMPRA_NUMERO) {
                pago.numeros = pago.numeros.add(suma);
            }
        }
        return new ArrayList<>(porBilletera.values());
    }

    /**
     * La parte de los gastos de cada uno: proporcional a su inscripción, hacia abajo al centavo; los centavos que sobran
     * van de a uno a las primeras billeteras. Así lo descontado suma exactamente los gastos.
     */
    private static void repartir(List<Pago> pagos, BigDecimal gastos) {
        if (gastos.signum() == 0) {
            return;
        }
        BigDecimal pozo = pagos.stream().map(p -> p.inscripcion).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal repartido = BigDecimal.ZERO;
        for (Pago pago : pagos) {
            pago.descuento = gastos.multiply(pago.inscripcion).divide(pozo, 2, RoundingMode.DOWN);
            repartido = repartido.add(pago.descuento);
        }
        BigDecimal sobra = gastos.subtract(repartido);
        for (int i = 0; sobra.signum() > 0; i = (i + 1) % pagos.size()) {
            Pago pago = pagos.get(i);
            if (pago.inscripcion.signum() > 0) {
                pago.descuento = pago.descuento.add(CENTAVO);
                sobra = sobra.subtract(CENTAVO);
            }
        }
    }

    private DestinatarioReintegro acreditarReintegro(
            Pago pago,
            Consumer<Movimiento> vincularEvento,
            String referencia,
            String descripcion,
            EntidadAuditoria entidadAuditoria,
            String entidadIdAuditoria,
            BigDecimal retenidoOpcional) {
        Billetera billetera = billeteraRepository.findConBloqueoPorId(pago.billeteraId).orElseThrow();
        BigDecimal monto = pago.devuelto();
        billetera.setSaldoDisponible(billetera.getSaldoDisponible().add(monto));
        billeteraRepository.save(billetera);

        Movimiento movimiento = new Movimiento();
        movimiento.setBilletera(billetera);
        vincularEvento.accept(movimiento);
        movimiento.setTipo(TipoMovimiento.REINTEGRO);
        movimiento.setMonto(monto);
        movimiento.setMoneda(billetera.getMoneda());
        movimiento.setSaldoResultante(billetera.getSaldoDisponible());
        movimiento.setEstado(EstadoMovimiento.CONFIRMADO);
        movimiento.setReferenciaExterna(referencia);
        movimiento.setDescripcion(Movimiento.truncarDescripcion(descripcion));
        Movimiento guardado = movimientoRepository.save(movimiento);

        Map<String, Object> detalle = new LinkedHashMap<>();
        detalle.put("movimientoId", guardado.getId());
        detalle.put("billeteraId", pago.billeteraId);
        detalle.put("monto", monto);
        if (retenidoOpcional != null) {
            detalle.put("retenido", retenidoOpcional);
        }
        Long usuarioId = billetera.getUsuario() != null ? billetera.getUsuario().getId() : null;
        if (usuarioId != null) {
            detalle.put("usuarioId", usuarioId);
        }
        auditoriaService.registrar(null, AccionAuditoria.REINTEGRO, entidadAuditoria, entidadIdAuditoria, detalle);
        return new DestinatarioReintegro(usuarioId, pago.billeteraId, monto);
    }

    /** $150,17, o $1100 sin centavos: como se lee en Mi billetera y en los mails. */
    public static String pesos(BigDecimal monto) {
        String conCentavos = monto.setScale(2, RoundingMode.UNNECESSARY).toPlainString().replace('.', ',');
        return "$" + (conCentavos.endsWith(",00") ? conCentavos.substring(0, conCentavos.length() - 3) : conCentavos);
    }

    private static final class Pago {
        private final Long billeteraId;
        private BigDecimal total = BigDecimal.ZERO;
        private BigDecimal inscripcion = BigDecimal.ZERO;
        private BigDecimal numeros = BigDecimal.ZERO;
        private BigDecimal descuento = BigDecimal.ZERO;

        private Pago(Long billeteraId) {
            this.billeteraId = billeteraId;
        }

        private BigDecimal devuelto() {
            return total.subtract(descuento);
        }
    }
}
