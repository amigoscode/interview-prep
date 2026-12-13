package com.amigoscode.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amigoscode.observability.web.CorrelationIdFilter;
import jakarta.servlet.ServletException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Task 2. The filter on its own, with Spring's mock request and response. Every request here runs
 * on the test thread, one after the other: exactly what Tomcat does with a thread it reuses.
 */
@Tag("task2")
class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    @DisplayName("Filter: a request without X-Request-Id gets a new id, in the response header and in the MDC while it runs")
    void generatesAnId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/orders");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> inTheMdc = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> inTheMdc.set(MDC.get("requestId")));

        String header = response.getHeader("X-Request-Id");
        assertThat(header).as("the X-Request-Id response header").isNotBlank();
        assertThat(inTheMdc.get()).as("MDC requestId while the request runs").isEqualTo(header);
    }

    @Test
    @DisplayName("Filter: a request with X-Request-Id: checkout-7f3a keeps that id, in the header and in the MDC")
    void keepsTheCallersId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/orders");
        request.addHeader("X-Request-Id", "checkout-7f3a");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> inTheMdc = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> inTheMdc.set(MDC.get("requestId")));

        assertThat(response.getHeader("X-Request-Id")).isEqualTo("checkout-7f3a");
        assertThat(inTheMdc.get()).isEqualTo("checkout-7f3a");
    }

    @Test
    @DisplayName("Filter: when a request ends, also with an exception, its id leaves the MDC: the next request on the thread gets its own")
    void doesNotLeakToTheNextRequest() throws Exception {
        MockHttpServletRequest first = new MockHttpServletRequest("POST", "/api/orders");
        first.addHeader("X-Request-Id", "first-request");
        AtomicReference<String> duringTheFirst = new AtomicReference<>();
        assertThatThrownBy(() -> filter.doFilter(first, new MockHttpServletResponse(), (req, res) -> {
            duringTheFirst.set(MDC.get("requestId"));
            throw new ServletException("the order failed");
        })).isInstanceOf(ServletException.class);
        String afterTheFirst = MDC.get("requestId");

        MockHttpServletResponse secondResponse = new MockHttpServletResponse();
        AtomicReference<String> duringTheSecond = new AtomicReference<>();
        filter.doFilter(new MockHttpServletRequest("POST", "/api/orders"), secondResponse,
                (req, res) -> duringTheSecond.set(MDC.get("requestId")));

        assertThat(duringTheFirst.get()).as("MDC requestId during the first request").isEqualTo("first-request");
        assertThat(afterTheFirst).as("MDC requestId after the first request failed").isNull();
        assertThat(duringTheSecond.get()).as("MDC requestId during the second request")
                .isNotNull().isNotEqualTo("first-request").isEqualTo(secondResponse.getHeader("X-Request-Id"));
        assertThat(MDC.get("requestId")).as("MDC requestId after the second request").isNull();
    }

    @Test
    @DisplayName("Filter: an X-Request-Id with a line break in it is not trusted (log injection): a new id is used")
    void doesNotTrustAnUnsafeId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/orders");
        String forged = "abc\n2026-01-01 ERROR Payment service is down";
        request.addHeader("X-Request-Id", forged);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> inTheMdc = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> inTheMdc.set(MDC.get("requestId")));

        assertThat(response.getHeader("X-Request-Id")).isNotBlank().isNotEqualTo(forged).doesNotContain("\n");
        assertThat(inTheMdc.get()).isEqualTo(response.getHeader("X-Request-Id"));
    }
}
