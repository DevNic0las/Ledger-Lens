package com.github.devnic0las.ledgerlens.security;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cota própria de {@code POST /imports}: limite por IP, teto diário global e reset no dia
 * seguinte. Teste de unidade do filtro, sem Spring nem banco.
 */
class RateLimitImportsTest {

    private static final Instant AGORA = Instant.parse("2026-12-21T12:00:00Z");

    @Test
    void respeitaCotaPorIpEDepoisTetoDiarioGlobal() throws Exception {
        var filter = filter(AGORA);
        var passadas = new AtomicInteger();

        var primeira = send(filter, "203.0.113.10", passadas);
        var segunda = send(filter, "203.0.113.10", passadas);
        assertEquals(200, primeira.getStatus());
        assertEquals(200, segunda.getStatus());
        assertEquals(2, passadas.get());

        var estouroIp = send(filter, "203.0.113.10", passadas);
        assertEquals(429, estouroIp.getStatus());
        assertTrue(estouroIp.getHeader("Retry-After") != null
                && Long.parseLong(estouroIp.getHeader("Retry-After")) > 0);
        assertTrue(estouroIp.getContentType().contains("application/problem+json"),
                estouroIp.getContentType());
        assertTrue(estouroIp.getContentAsString().contains("\"code\":\"LIMITE_DE_USO\""),
                estouroIp.getContentAsString());
        assertTrue(estouroIp.getContentAsString().contains("\"message\""),
                estouroIp.getContentAsString());
        assertTrue(estouroIp.getContentAsString().contains("\"retryAfterSeconds\""),
                estouroIp.getContentAsString());
        assertEquals(2, passadas.get());

        // Outro IP ainda passa, mas o teto global de 3 é compartilhado.
        var outroIp = send(filter, "203.0.113.20", passadas);
        assertEquals(200, outroIp.getStatus());
        assertEquals(3, passadas.get());

        var estouroGlobal = send(filter, "203.0.113.20", passadas);
        assertEquals(429, estouroGlobal.getStatus());
        assertTrue(estouroGlobal.getHeader("Retry-After") != null);
        assertEquals(3, passadas.get());
    }

    @Test
    void tetoDiarioResetaNoDiaSeguinte() throws Exception {
        var clock = new MutableClock(AGORA);
        var filter = filter(clock);
        var passadas = new AtomicInteger();

        for (int i = 0; i < 3; i++) {
            assertEquals(200, send(filter, "203.0.113." + (30 + i), passadas).getStatus());
        }
        assertEquals(429, send(filter, "203.0.113.40", passadas).getStatus());

        clock.set(AGORA.plus(Duration.ofDays(1)));

        assertEquals(200, send(filter, "203.0.113.40", passadas).getStatus());
    }

    private static RateLimitFilter filter(Instant instant) {
        return filter(Clock.fixed(instant, ZoneOffset.UTC));
    }

    private static RateLimitFilter filter(Clock clock) {
        var properties = new RateLimitProperties(
                true, 5, 60, Duration.ofMinutes(10), 10000,
                2, Duration.ofMinutes(10), 3);
        return new RateLimitFilter(properties, new ObjectMapper(), clock);
    }

    private static MockHttpServletResponse send(RateLimitFilter filter, String ip,
                                                AtomicInteger passadas) throws Exception {
        var request = new MockHttpServletRequest("POST", "/imports");
        request.setRemoteAddr(ip);
        var response = new MockHttpServletResponse();
        FilterChain chain = (req, res) -> passadas.incrementAndGet();
        filter.doFilter(request, response, chain);
        return response;
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        MutableClock(Instant instant) {
            this.instant = instant;
        }

        void set(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
