package com.github.devnic0las.ledgerlens.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Limites do rate limit em memória.
 *
 * <p>Valores configuráveis por propriedade para que o limite da demo não fique cravado no
 * código: o teste de 429 precisa de números pequenos e previsíveis, e a demo pode subir com
 * outro teto sem recompilar.
 */
@ConfigurationProperties("ledgerlens.rate-limit")
public record RateLimitProperties(
        /** Liga/desliga o filtro. Em teste fica desligado para não misturar cenários. */
        @DefaultValue("true") boolean enabled,
        /** Requisições por minuto para {@code POST /transactions/suggest-account}. */
        @DefaultValue("5") int suggestAccountPerMinute,
        /** Requisições por minuto para os demais endpoints protegidos. */
        @DefaultValue("60") int defaultPerMinute,
        /** Tempo sem uso após o qual o balde de um IP é descartado do cache. */
        @DefaultValue("10m") Duration bucketTtl,
        /** Teto de baldes em memória, para o mapa não crescer sem limite sob ataque. */
        @DefaultValue("10000") long maxBuckets,
        /** Chamadas a {@code POST /imports} permitidas por IP na janela configurada. */
        @DefaultValue("5") int importsPerWindow,
        /** Janela da cota por IP de {@code POST /imports}. */
        @DefaultValue("10m") Duration importsWindow,
        /** Teto diário global de chamadas a {@code POST /imports}, somando todos os IPs. */
        @DefaultValue("200") int importsGlobalDaily) {
}
