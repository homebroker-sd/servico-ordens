package br.com.homebroker.ordens.dto;

import java.math.BigDecimal;
// Formato JSON que o endpoint de cotacoes devera retornar.
public record CotacaoResponse(String symbol, BigDecimal price) { }
