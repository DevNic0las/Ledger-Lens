package com.github.devnic0las.ledgerlens.imports;

/**
 * Linha ou resposta da extração fora do contrato. O índice é baseado em zero e a mensagem não
 * carrega valor, descrição nem outro dado financeiro da linha.
 */
public class ExtracaoInvalidaException extends RuntimeException {

    private final int indiceLinha;

    public ExtracaoInvalidaException(String message) {
        this(-1, message);
    }

    public ExtracaoInvalidaException(int indiceLinha, String message) {
        super(indiceLinha >= 0 ? "Linha " + indiceLinha + ": " + message : message);
        this.indiceLinha = indiceLinha;
    }

    public int indiceLinha() {
        return indiceLinha;
    }
}
