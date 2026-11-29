package br.com.homebroker.ordens.dto;

import br.com.homebroker.ordens.model.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

// DTO para nao expor a entidade JPA diretamente.
public record OrdemResponse(UUID ordemId, Long contaId, String ticker, Integer quantidade,
        TipoOrdem tipo, StatusOrdem status, BigDecimal precoUnitario, BigDecimal valorTotal,
        String mensagem, LocalDateTime dataCriacao) {
    public static OrdemResponse from(Ordem o) {
        return new OrdemResponse(o.getUuid(), o.getContaId(), o.getTicker(), o.getQuantidade(), o.getTipo(),
                o.getStatus(), o.getPrecoUnitario(), o.getValorTotal(), o.getMensagem(), o.getDataCriacao());
    }
}
