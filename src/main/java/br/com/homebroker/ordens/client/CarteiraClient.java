package br.com.homebroker.ordens.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Cliente HTTP do servico de carteira.
 *
 * Todas as chamadas levam uma chave (operacaoId / negocioId) e a carteira as trata de forma
 * idempotente. Por isso e seguro repetir em caso de timeout ou 503: se a primeira tentativa ja
 * tinha sido aplicada, a repeticao nao tem efeito. Repetimos com backoff exponencial + jitter
 * (espera aleatoria) para que varias threads nao tentem de novo todas ao mesmo tempo.
 */
@Component
public class CarteiraClient {

    private static final Logger log = LoggerFactory.getLogger(CarteiraClient.class);
    private static final int TENTATIVAS = 4;

    private final RestClient http;

    public CarteiraClient(@Value("${services.carteira.url}") String url) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Duration.ofSeconds(2));
        f.setReadTimeout(Duration.ofSeconds(8));
        this.http = RestClient.builder().baseUrl(url).requestFactory(f).build();
    }

    public void reservarSaldo(Long contaId, UUID ordemId, BigDecimal valor) {
        post("/contas/{id}/reservas/saldo", contaId, Map.of("operacaoId", ordemId, "valor", valor));
    }

    public void liberarSaldo(Long contaId, UUID ordemId, BigDecimal valor) {
        post("/contas/{id}/reservas/saldo/liberar", contaId, Map.of("operacaoId", ordemId, "valor", valor));
    }

    public void reservarAtivo(Long contaId, UUID ordemId, String ticker, BigDecimal quantidade) {
        post("/contas/{id}/reservas/ativo", contaId,
                Map.of("operacaoId", ordemId, "ticker", ticker, "quantidade", quantidade));
    }

    public void liberarAtivo(Long contaId, UUID ordemId, String ticker, BigDecimal quantidade) {
        post("/contas/{id}/reservas/ativo/liberar", contaId,
                Map.of("operacaoId", ordemId, "ticker", ticker, "quantidade", quantidade));
    }

    public void liquidar(Map<String, Object> negocio) {
        executarComRetry(() -> http.post().uri("/liquidacoes").body(negocio).retrieve().toBodilessEntity());
    }

    private void post(String uri, Long contaId, Map<String, Object> corpo) {
        executarComRetry(() -> http.post().uri(uri, contaId).body(corpo).retrieve().toBodilessEntity());
    }

    private void executarComRetry(Runnable chamada) {
        long espera = 100;
        for (int tentativa = 1; ; tentativa++) {
            try {
                chamada.run();
                return;
            } catch (HttpStatusCodeException e) {
                HttpStatusCode s = e.getStatusCode();
                if (s.is4xxClientError()) {
                    // A carteira recusou (sem saldo, conta inexistente...): repetir nao adianta.
                    throw new CarteiraRecusouException(extrairMensagem(e));
                }
                if (tentativa >= TENTATIVAS) throw new CarteiraIndisponivelException(e.getMessage());
            } catch (ResourceAccessException e) {
                if (tentativa >= TENTATIVAS) throw new CarteiraIndisponivelException(e.getMessage());
            }
            log.debug("Carteira indisponivel, tentativa {} de {}", tentativa, TENTATIVAS);
            dormir(espera + ThreadLocalRandom.current().nextLong(espera));
            espera *= 2;
        }
    }

    private static String extrairMensagem(HttpStatusCodeException e) {
        String corpo = e.getResponseBodyAsString();
        int i = corpo.indexOf("\"mensagem\":\"");
        if (i >= 0) {
            int ini = i + 12;
            int fim = corpo.indexOf('"', ini);
            if (fim > ini) return corpo.substring(ini, fim);
        }
        return "Carteira recusou a operacao (" + e.getStatusCode().value() + ")";
    }

    private static void dormir(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CarteiraIndisponivelException("interrompido");
        }
    }

    public static class CarteiraRecusouException extends RuntimeException {
        public CarteiraRecusouException(String msg) { super(msg); }
    }

    public static class CarteiraIndisponivelException extends RuntimeException {
        public CarteiraIndisponivelException(String msg) { super(msg); }
    }
}
