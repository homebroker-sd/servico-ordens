package br.com.homebroker.ordens.client;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/**
 * Cliente HTTP do servico de carteira.
 *
 * Todas as chamadas levam uma chave (id da ordem ou do negocio) e a carteira as trata de forma
 * idempotente. Por isso e seguro repetir em caso de falha de rede ou 503: se a primeira tentativa
 * ja tinha sido aplicada, a repeticao nao tem efeito.
 */
@Component
public class CarteiraClient {

    private static final int TENTATIVAS = 3;

    private final RestClient http;

    public CarteiraClient(@Value("${services.carteira.url}") String url) {
        this.http = RestClient.create(url);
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
            dormir(200L * tentativa);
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
