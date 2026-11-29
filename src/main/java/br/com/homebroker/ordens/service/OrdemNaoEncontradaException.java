package br.com.homebroker.ordens.service;
public class OrdemNaoEncontradaException extends RuntimeException {
    public OrdemNaoEncontradaException(String mensagem) { super(mensagem); }
}
