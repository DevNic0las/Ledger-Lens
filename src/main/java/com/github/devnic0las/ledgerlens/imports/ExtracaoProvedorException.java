package com.github.devnic0las.ledgerlens.imports;

/**
 * Falha ao falar com o provedor de visão. {@code TIMEOUT} vira 504; {@code FALHA} vira 502.
 * A causa original fica disponível para diagnóstico, nunca no corpo da resposta.
 */
public class ExtracaoProvedorException extends RuntimeException {

    public enum Tipo {
        TIMEOUT,
        FALHA
    }

    private final Tipo tipo;

    public ExtracaoProvedorException(Tipo tipo, String message, Throwable cause) {
        super(message, cause);
        this.tipo = tipo;
    }

    public Tipo tipo() {
        return tipo;
    }
}
