package br.com.homebroker.ordens.dto;
// Resposta esperada do endpoint proposto no servico de carteira.
public record MovimentacaoCarteiraResponse(boolean sucesso, String mensagem) { }
