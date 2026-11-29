package br.com.homebroker.ordens.dto;

import br.com.homebroker.ordens.model.TipoOrdem;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record CriarOrdemRequest(@NotNull Long contaId, @NotBlank String ticker,
                                @NotNull @Positive Integer quantidade, @NotNull TipoOrdem tipo) { }
