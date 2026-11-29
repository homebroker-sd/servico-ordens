package br.com.homebroker.ordens.client;

import br.com.homebroker.ordens.dto.*;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

// Endpoint proposto; a carteira deve tratar ordemId como chave idempotente.
@FeignClient(name = "carteira-service", url = "${services.carteira.url}")
public interface CarteiraClient {
    @PostMapping("/api/carteira/movimentacoes")
    MovimentacaoCarteiraResponse movimentar(@RequestBody MovimentacaoCarteiraRequest request);
}
