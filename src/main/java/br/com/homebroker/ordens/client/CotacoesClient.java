package br.com.homebroker.ordens.client;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.util.Optional;

/** Preco de referencia (Binance) para validar o preco das ordens e montar ordens a mercado. */
@Component
public class CotacoesClient {

    record Cotacao(String symbol, BigDecimal price) { }

    private final RestClient http;

    public CotacoesClient(@Value("${services.cotacoes.url}") String url) {
        this.http = RestClient.create(url);
    }

    /** Preco em USDT do ativo (ex.: "BTC"). Vazio se o servico estiver fora ou nao conhecer o ativo. */
    public Optional<BigDecimal> preco(String ticker) {
        try {
            Cotacao c = http.get().uri("/quotes/{t}", ticker).retrieve().body(Cotacao.class);
            return Optional.ofNullable(c == null ? null : c.price());
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}
