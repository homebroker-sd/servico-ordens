package br.com.homebroker.ordens.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/** Preco de referencia (Binance) para validar a banda de preco e montar ordens a mercado. */
@Component
public class CotacoesClient {

    private static final Logger log = LoggerFactory.getLogger(CotacoesClient.class);
    private static final long VALIDADE_MS = 3000;

    record Cotacao(String symbol, BigDecimal price) { }

    private record Cache(Map<String, BigDecimal> precos, long obtidoEm) { }

    private final RestClient http;
    private final AtomicReference<Cache> cache = new AtomicReference<>(new Cache(Map.of(), 0));

    public CotacoesClient(@Value("${services.cotacoes.url}") String url) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Duration.ofSeconds(1));
        f.setReadTimeout(Duration.ofSeconds(2));
        this.http = RestClient.builder().baseUrl(url).requestFactory(f).build();
    }

    /** Preco em USDT do ativo (ex.: "BTC" -> BTCUSDT). Vazio se o servico estiver fora. */
    public Optional<BigDecimal> preco(String ticker) {
        return Optional.ofNullable(precos().get(ticker + "USDT"));
    }

    public Map<String, BigDecimal> precos() {
        Cache atual = cache.get();
        if (System.currentTimeMillis() - atual.obtidoEm() < VALIDADE_MS) return atual.precos();
        try {
            List<Cotacao> lista = http.get().uri("/quotes").retrieve()
                    .body(new ParameterizedTypeReference<List<Cotacao>>() { });
            Map<String, BigDecimal> m = new HashMap<>();
            if (lista != null) lista.forEach(c -> m.put(c.symbol(), c.price()));
            Cache novo = new Cache(Map.copyOf(m), System.currentTimeMillis());
            cache.set(novo);
            return novo.precos();
        } catch (Exception e) {
            log.warn("Servico de cotacoes indisponivel: {}", e.getMessage());
            return atual.precos();
        }
    }
}
