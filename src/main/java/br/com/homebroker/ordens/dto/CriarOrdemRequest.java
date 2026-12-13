package br.com.homebroker.ordens.dto;

import br.com.homebroker.ordens.livro.LivroOfertas.Lado;
import br.com.homebroker.ordens.model.TipoOrdem;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;

/** preco e obrigatorio para LIMITE e ignorado para MERCADO. */
public record CriarOrdemRequest(
        @NotNull Long contaId,
        @NotBlank String ticker,
        @NotNull Lado lado,
        TipoOrdem tipo,
        @NotNull @Positive BigDecimal quantidade,
        @Positive BigDecimal preco
) { }
