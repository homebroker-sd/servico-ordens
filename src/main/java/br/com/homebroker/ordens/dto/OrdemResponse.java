package br.com.homebroker.ordens.dto;

import br.com.homebroker.ordens.livro.LivroOfertas.Lado;
import br.com.homebroker.ordens.model.Ordem;
import br.com.homebroker.ordens.model.StatusOrdem;
import br.com.homebroker.ordens.model.TipoOrdem;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record OrdemResponse(UUID id, Long contaId, String ticker, Lado lado, TipoOrdem tipo,
                            BigDecimal precoLimite, BigDecimal quantidade, BigDecimal quantidadeExecutada,
                            StatusOrdem status, String mensagem, Instant criadaEm, Instant atualizadaEm) {
    public static OrdemResponse de(Ordem o) {
        return new OrdemResponse(o.getId(), o.getContaId(), o.getTicker(), o.getLado(), o.getTipo(),
                o.getPrecoLimite().stripTrailingZeros(), o.getQuantidade().stripTrailingZeros(),
                o.getQuantidadeExecutada().stripTrailingZeros(), o.getStatus(), o.getMensagem(),
                o.getCriadaEm(), o.getAtualizadaEm());
    }
}
