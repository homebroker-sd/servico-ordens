package br.com.homebroker.ordens.model;

/**
 * PENDENTE: gravada, reservando saldo/ativo na carteira.
 * ABERTA/PARCIAL: no livro esperando contraparte. EXECUTADA: totalmente casada.
 * CANCELADA: retirada (pelo usuario ou ordem a mercado sem contraparte suficiente).
 * REJEITADA: nao entrou no livro (sem saldo, preco fora da banda etc.).
 */
public enum StatusOrdem { PENDENTE, ABERTA, PARCIAL, EXECUTADA, CANCELADA, REJEITADA }
