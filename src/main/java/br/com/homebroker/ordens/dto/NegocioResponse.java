package br.com.homebroker.ordens.dto;

import br.com.homebroker.ordens.model.Negocio;
import br.com.homebroker.ordens.model.StatusNegocio;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record NegocioResponse(UUID id, String ticker, Long compradorId, Long vendedorId, BigDecimal quantidade,
                              BigDecimal preco, BigDecimal valor, StatusNegocio status, Instant criadoEm) {
    public static NegocioResponse de(Negocio n) {
        return new NegocioResponse(n.getId(), n.getTicker(), n.getCompradorId(), n.getVendedorId(),
                n.getQuantidade().stripTrailingZeros(), n.getPreco().stripTrailingZeros(),
                n.getValor().stripTrailingZeros(), n.getStatus(), n.getCriadoEm());
    }
}
