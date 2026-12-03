package com.hydra.pica.plataforma_pica.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * El id de cada request (RNF-OBS-01): el del header si es válido, si no un UUID, en el MDC mientras dura el pedido y
 * de vuelta en la respuesta. Que el filtro vaya antes de Spring Security lo prueba {@code RequestIdIntegracionTest}.
 */
class RequestIdFilterTest {

    private final RequestIdFilter filtro = new RequestIdFilter();
    private final MockHttpServletResponse respuesta = new MockHttpServletResponse();
    private final AtomicReference<String> idEnLaCadena = new AtomicReference<>();
    private final FilterChain cadena = (req, res) -> idEnLaCadena.set(MDC.get(RequestIdFilter.MDC_KEY));

    @AfterEach
    void limpiarMdc() {
        MDC.clear();
    }

    @Test
    void siElPedidoMandaElHeaderVuelveElMismo() throws Exception {
        MockHttpServletRequest pedido = pedidoCon("front-1234_abc.9");

        filtro.doFilter(pedido, respuesta, cadena);

        assertThat(respuesta.getHeader(RequestIdFilter.HEADER)).isEqualTo("front-1234_abc.9");
        assertThat(idEnLaCadena.get()).isEqualTo("front-1234_abc.9");
    }

    @Test
    void sinHeaderSeGeneraUnUuid() throws Exception {
        filtro.doFilter(new MockHttpServletRequest(), respuesta, cadena);

        String requestId = respuesta.getHeader(RequestIdFilter.HEADER);
        assertThat(UUID.fromString(requestId).toString()).isEqualTo(requestId);
        assertThat(idEnLaCadena.get()).isEqualTo(requestId);
    }

    @ParameterizedTest(name = "\"{0}\"")
    @MethodSource("headersInvalidos")
    void unHeaderInvalidoSeReemplazaPorUnUuid(String invalido) throws Exception {
        filtro.doFilter(pedidoCon(invalido), respuesta, cadena);

        String requestId = respuesta.getHeader(RequestIdFilter.HEADER);
        assertThat(requestId).isNotEqualTo(invalido);
        assertThat(UUID.fromString(requestId).toString()).isEqualTo(requestId);
    }

    @Test
    void elMdcQuedaLimpioAlTerminar() throws Exception {
        filtro.doFilter(pedidoCon("id-del-anterior"), respuesta, cadena);

        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void elMdcQuedaLimpioAunqueLaCadenaFalle() {
        FilterChain queFalla = (req, res) -> {
            throw new ServletException("falla");
        };

        assertThatThrownBy(() -> filtro.doFilter(pedidoCon("id-que-falla"), respuesta, queFalla))
                .isInstanceOf(ServletException.class);
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void elProblemDetailLlevaElIdDelRequest() {
        ProblemDetail problema = ProblemDetail.forStatus(HttpStatus.NOT_FOUND);
        MDC.put(RequestIdFilter.MDC_KEY, "id-del-error");

        RequestIdFilter.agregarA(problema);

        assertThat(problema.getProperties()).containsEntry("requestId", "id-del-error");
    }

    @Test
    void fueraDeUnRequestElProblemDetailNoLlevaId() {
        ProblemDetail problema = ProblemDetail.forStatus(HttpStatus.NOT_FOUND);

        RequestIdFilter.agregarA(problema);

        assertThat(problema.getProperties()).isNull();
    }

    static Stream<String> headersInvalidos() {
        // un salto de línea no llega al filtro: lo rechaza antes el StrictHttpFirewall de Spring Security
        return Stream.of("con espacio", "a;b=c", "<script>", "x".repeat(65), "");
    }

    private static MockHttpServletRequest pedidoCon(String requestId) {
        MockHttpServletRequest pedido = new MockHttpServletRequest();
        pedido.addHeader(RequestIdFilter.HEADER, requestId);
        return pedido;
    }
}
