package br.com.homebroker.ordens.dto;

public record MetricasResponse(long ordensRecebidas, long ordensRejeitadas, long negocios,
                               long negociosPendentesLiquidacao, int ordensNosLivros, long esperasPorLockDoLivro,
                               long requisicoesIdempotentesRepetidas) { }
