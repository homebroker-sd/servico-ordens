package br.com.homebroker.ordens.dto;

import br.com.homebroker.ordens.model.TipoOrdem;
import java.math.BigDecimal;
import java.util.UUID;

// Contrato proposto para a carteira executar a operacao completa.
public record MovimentacaoCarteiraRequest(UUID ordemId, Long contaId, String ticker,
        Integer quantidade, TipoOrdem tipo, BigDecimal precoUnitario, BigDecimal valorTotal) { }
