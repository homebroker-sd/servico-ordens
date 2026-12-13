package br.com.homebroker.ordens.service;

public final class Excecoes {
    private Excecoes() { }

    public static class OrdemInvalidaException extends RuntimeException {
        public OrdemInvalidaException(String msg) { super(msg); }
    }

    public static class OrdemNaoEncontradaException extends RuntimeException {
        public OrdemNaoEncontradaException(String msg) { super(msg); }
    }

    public static class ConflitoException extends RuntimeException {
        public ConflitoException(String msg) { super(msg); }
    }
}
