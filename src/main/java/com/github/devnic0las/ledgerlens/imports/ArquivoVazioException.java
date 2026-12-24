package com.github.devnic0las.ledgerlens.imports;

public class ArquivoVazioException extends RuntimeException {

    public ArquivoVazioException() {
        super("The uploaded file is empty");
    }
}
