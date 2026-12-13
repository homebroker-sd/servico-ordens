package br.com.homebroker.ordens.service;

import br.com.homebroker.ordens.client.CarteiraClient;
import br.com.homebroker.ordens.model.Negocio;
import br.com.homebroker.ordens.model.StatusNegocio;
import br.com.homebroker.ordens.repository.NegocioRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Liquida os negocios na carteira, fora do lock do livro e em paralelo (uma thread virtual por
 * negocio). O livro continua casando ordens enquanto a carteira processa as transferencias.
 *
 * Consistencia eventual: se a carteira estiver fora do ar, o negocio fica PENDENTE_LIQUIDACAO e
 * a tarefa agendada tenta de novo a cada 5s. Como a carteira e idempotente pelo id do negocio,
 * repetir nunca transfere duas vezes.
 */
@Service
public class LiquidacaoService {

    private static final Logger log = LoggerFactory.getLogger(LiquidacaoService.class);

    private final NegocioRepository negocios;
    private final CarteiraClient carteira;
    private final TransactionTemplate tx;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    /** Evita que a thread assincrona e a tarefa agendada liquidem o mesmo negocio ao mesmo tempo. */
    private final Set<UUID> emAndamento = ConcurrentHashMap.newKeySet();

    public LiquidacaoService(NegocioRepository negocios, CarteiraClient carteira, TransactionTemplate tx) {
        this.negocios = negocios;
        this.carteira = carteira;
        this.tx = tx;
    }

    public void liquidarEmParalelo(List<UUID> ids) {
        for (UUID id : ids) executor.execute(() -> liquidar(id));
    }

    void liquidar(UUID id) {
        if (!emAndamento.add(id)) return;
        try {
            Negocio n = negocios.findById(id).orElse(null);
            if (n == null || n.getStatus() == StatusNegocio.LIQUIDADO) return;
            Map<String, Object> corpo = new LinkedHashMap<>();
            corpo.put("negocioId", n.getId());
            corpo.put("compradorId", n.getCompradorId());
            corpo.put("vendedorId", n.getVendedorId());
            corpo.put("ticker", n.getTicker());
            corpo.put("quantidade", n.getQuantidade());
            corpo.put("preco", n.getPreco());
            corpo.put("reservaConsumida", n.getReservaConsumida());
            try {
                carteira.liquidar(corpo);
                atualizar(id, null);
            } catch (RuntimeException e) {
                log.warn("Liquidacao do negocio {} falhou (sera repetida): {}", id, e.getMessage());
                atualizar(id, e.getMessage());
            }
        } finally {
            emAndamento.remove(id);
        }
    }

    private void atualizar(UUID id, String erro) {
        tx.executeWithoutResult(s -> negocios.findById(id).ifPresent(n -> {
            if (erro == null) n.marcarLiquidado();
            else n.registrarFalha(erro);
        }));
    }

    @Scheduled(fixedDelay = 5000, initialDelay = 5000)
    public void repetirPendentes() {
        Instant limite = Instant.now().minus(Duration.ofSeconds(3));
        List<Negocio> pendentes = negocios.findByStatusOrderByCriadoEmAsc(StatusNegocio.PENDENTE_LIQUIDACAO);
        pendentes.stream()
                .filter(n -> n.getCriadoEm().isBefore(limite))
                .forEach(n -> executor.execute(() -> liquidar(n.getId())));
    }

    @PreDestroy
    public void encerrar() {
        executor.shutdown();
    }
}
