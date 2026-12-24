package com.github.devnic0las.ledgerlens.imports;

/**
 * Limite de uso do provedor de visão (ou da própria API) atingido. Carrega o tempo sugerido para
 * nova tentativa, que a borda publica no header {@code Retry-After}.
 */
public class LimiteDeUsoException extends RuntimeException {

    private final long retryAfterSeconds;

    public LimiteDeUsoException(long retryAfterSeconds) {
        super("Usage limit reached");
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
