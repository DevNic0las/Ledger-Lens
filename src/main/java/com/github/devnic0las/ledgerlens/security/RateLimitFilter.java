package com.github.devnic0las.ledgerlens.security;

import com.github.devnic0las.ledgerlens.api.ErrorCode;
import tools.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.Refill;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Rate limit em memória, por IP e por categoria de endpoint, executado <b>antes</b> da
 * autenticação.
 *
 * <p>Antes da autenticação de propósito: a força bruta numa senha errada não deve ser gratuita.
 * Se o filtro viesse depois, cada tentativa inválida já teria custado um BCrypt.
 *
 * <p>Dois baldes independentes por IP: um para {@code POST /transactions/suggest-account}
 * (endpoint que gasta token de provedor externo) e outro para o resto. Separar as categorias
 * evita que listar o extrato consuma a cota de sugestões e vice-versa.
 *
 * <p>O cache expira baldes sem uso e tem teto de tamanho: sem isso, um atacante que rotacione
 * IPs faria o mapa crescer sem limite — o rate limit viraria o próprio vetor de consumo de
 * memória.
 *
 * <p><b>IP real atrás de proxy:</b> o Render termina TLS num proxy e encaminha o pedido com
 * {@code X-Forwarded-For}. Ler esse header diretamente é inseguro: qualquer cliente pode
 * forjá-lo e escolher o próprio balde. Por isso o IP vem de {@code request.getRemoteAddr()},
 * resolvido pelo Spring a partir dos headers confiáveis quando
 * {@code server.forward-headers-strategy=framework} está ligado — nesse modo o Spring só
 * aceita o encaminhamento do próprio proxy (o {@code ForwardedHeaderFilter} reescreve a
 * requisição), em vez de confiar no header bruto.
 */
class RateLimitFilter extends OncePerRequestFilter {

  /** Endpoint que consome provedor externo: cota separada e bem menor. */
  private static final String SUGGEST_PATH = "/transactions/suggest-account";

  /** Categorias de balde. O nome entra na chave do cache junto com o IP. */
  private enum Category {
    SUGGEST,
    DEFAULT
  }

  private final RateLimitProperties properties;
  private final ObjectMapper objectMapper;
  private final Cache<String, Bucket> buckets;

  private final Bandwidth suggestBandwidth;
  private final Bandwidth defaultBandwidth;

  RateLimitFilter(RateLimitProperties properties, ObjectMapper objectMapper) {
    this.properties = properties;
    this.objectMapper = objectMapper;
    this.buckets = Caffeine.newBuilder()
            .expireAfterAccess(properties.bucketTtl())
            .maximumSize(properties.maxBuckets())
            .build();
    this.suggestBandwidth = perMinute(properties.suggestAccountPerMinute());
    this.defaultBandwidth = perMinute(properties.defaultPerMinute());
  }

  private static Bandwidth perMinute(int requests) {
    return Bandwidth.classic(requests, Refill.greedy(requests, Duration.ofMinutes(1)));
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    if (!properties.enabled()) {
      return true;
    }
    // Preflight CORS fica fora: o navegador manda um OPTIONS antes de cada requisição que
    // não é "simples", e cobrar cota por ele puniria o cliente duas vezes pela mesma chamada
    // (uma no preflight, outra na requisição real). O preflight é resolvido pelo CorsFilter,
    // que roda antes deste filtro.
    if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
      return true;
    }
    // O health check fica fora: um orquestrador precisa saber se o processo está vivo mesmo
    // quando o tráfego estourou a cota, e o health não custa banco nem provedor.
    return "/actuator/health".equals(request.getRequestURI());
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                  FilterChain filterChain) throws ServletException, IOException {
    var category = categoryOf(request);
    var key = request.getRemoteAddr() + '|' + category.name();
    var bucket = buckets.get(key, ignored -> newBucket(category));

    ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
    if (probe.isConsumed()) {
      response.setHeader("X-RateLimit-Remaining", Long.toString(probe.getRemainingTokens()));
      filterChain.doFilter(request, response);
      return;
    }

    long retryAfterSeconds = Math.max(1,
            TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill()) + 1);
    response.setHeader("Retry-After", Long.toString(retryAfterSeconds));

    var detail = "Too many requests for this endpoint. Retry after " + retryAfterSeconds + " seconds.";
    var problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, detail);
    problem.setTitle("Too Many Requests");
    // code: o front decide por ele que precisa esperar, sem interpretar o texto do detail.
    problem.setProperty("code", ErrorCode.RATE_LIMITED.code());
    problem.setProperty("message", detail);
    problem.setProperty("retryAfterSeconds", retryAfterSeconds);

    response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    objectMapper.writeValue(response.getOutputStream(), problem);
  }

  private Category categoryOf(HttpServletRequest request) {
    return SUGGEST_PATH.equals(request.getRequestURI()) ? Category.SUGGEST : Category.DEFAULT;
  }

  private Bucket newBucket(Category category) {
    var bandwidth = category == Category.SUGGEST ? suggestBandwidth : defaultBandwidth;
    return Bucket.builder().addLimit(bandwidth).build();
  }
}
