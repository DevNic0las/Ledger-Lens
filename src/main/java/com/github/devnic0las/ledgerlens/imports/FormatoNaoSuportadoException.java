package com.github.devnic0las.ledgerlens.imports;

public class FormatoNaoSuportadoException extends RuntimeException {

    public FormatoNaoSuportadoException() {
        super("Unsupported file type");
    }
}
