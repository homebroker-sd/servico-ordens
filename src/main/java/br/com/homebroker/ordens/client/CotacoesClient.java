package br.com.homebroker.ordens.client;

import br.com.homebroker.ordens.dto.CotacaoResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

// Endpoint proposto; ainda precisa ser criado no servico de cotacoes.
@FeignClient(name = "cotacoes-service", url = "${services.cotacoes.url}")
public interface CotacoesClient {
    @GetMapping("/api/cotacoes/{symbol}")
    CotacaoResponse consultarCotacao(@PathVariable("symbol") String symbol);
}
