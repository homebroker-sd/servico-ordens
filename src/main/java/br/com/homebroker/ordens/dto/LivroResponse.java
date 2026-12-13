package br.com.homebroker.ordens.dto;

import br.com.homebroker.ordens.livro.LivroOfertas.Nivel;

import java.math.BigDecimal;
import java.util.List;

public record LivroResponse(String ticker, BigDecimal precoReferencia, List<Nivel> compras, List<Nivel> vendas) { }
