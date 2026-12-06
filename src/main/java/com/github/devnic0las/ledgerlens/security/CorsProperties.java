package com.github.devnic0las.ledgerlens.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Origens autorizadas a chamar a API de um navegador (CORS).
 *
 * <p>Vem de {@code ledgerlens.cors.allowed-origins} / {@code LEDGERLENS_CORS_ALLOWED_ORIGINS},
 * lista separada por vírgula. <b>O padrão é vazio</b>: em produção nenhuma origem é liberada
 * por omissão, e quem precisa do front publica a origem explicitamente. Liberar tudo por padrão
 * transformaria um esquecimento de configuração em exposição.
 *
 * <p>A origem é comparada pelo Spring exatamente como veio, então não pode ter barra no final
 * ({@code https://app.pages.dev}, não {@code https://app.pages.dev/}).
 */
@ConfigurationProperties("ledgerlens.cors")
public record CorsProperties(List<String> allowedOrigins) {

  public CorsProperties {
    // Vírgula com espaço ("a, b") e valor em branco são comuns em variável de ambiente
    // digitada à mão; normalizar aqui evita uma origem que nunca casa por causa de um espaço.
    allowedOrigins = allowedOrigins == null
            ? List.of()
            : allowedOrigins.stream()
                    .filter(origin -> origin != null && !origin.isBlank())
                    .map(String::trim)
                    .toList();
  }
}
