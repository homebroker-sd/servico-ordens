package br.com.homebroker.ordens.service;

import br.com.homebroker.ordens.client.CarteiraClient;
import br.com.homebroker.ordens.client.CarteiraClient.CarteiraIndisponivelException;
import br.com.homebroker.ordens.client.CarteiraClient.CarteiraRecusouException;
import br.com.homebroker.ordens.client.CotacoesClient;
import br.com.homebroker.ordens.dto.*;
import br.com.homebroker.ordens.livro.GerenciadorLivros;
import br.com.homebroker.ordens.livro.LivroOfertas;
import br.com.homebroker.ordens.livro.LivroOfertas.Execucao;
import br.com.homebroker.ordens.livro.LivroOfertas.Lado;
import br.com.homebroker.ordens.livro.LivroOfertas.Oferta;
import br.com.homebroker.ordens.model.*;
import br.com.homebroker.ordens.repository.NegocioRepository;
import br.com.homebroker.ordens.repository.OrdemRepository;
import br.com.homebroker.ordens.service.Excecoes.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Fluxo de uma ordem (uma pequena "saga" entre dois servicos):
 *
 *  1. Idempotencia: a mesma Idempotency-Key devolve a mesma ordem (clique duplo, retry do front).
 *  2. Reserva na carteira: compra bloqueia quantidade x preco limite em USDT; venda bloqueia o ativo.
 *     Quem nao tem saldo/ativo e rejeitado aqui. Nada e debitado ainda.
 *  3. Casamento no livro do ativo, com o lock do ativo. A compra so executa contra vendas de OUTROS
 *     usuarios que ja estao no livro. Se nao houver vendedor, a ordem fica aberta esperando.
 *     Ainda com o lock, os negocios e o novo estado das ordens sao gravados numa transacao.
 *  4. Liquidacao (fora do lock, assincrona): a carteira transfere dinheiro e ativo entre as contas.
 *     Se falhar, o negocio fica pendente e e repetido ate dar certo (idempotente pelo id do negocio).
 *  5. Compensacao: ordem rejeitada/cancelada/a mercado devolve o que sobrou da reserva.
 */
@Service
public class OrdemService {

    private static final Logger log = LoggerFactory.getLogger(OrdemService.class);
    private static final int ESCALA = 8;
    private static final List<StatusOrdem> ATIVAS = List.of(StatusOrdem.ABERTA, StatusOrdem.PARCIAL);

    private final OrdemRepository ordens;
    private final NegocioRepository negocios;
    private final CarteiraClient carteira;
    private final CotacoesClient cotacoes;
    private final LiquidacaoService liquidacao;
    private final TransactionTemplate tx;
    private final GerenciadorLivros livros;
    private final Set<String> ativosPermitidos;
    private final BigDecimal banda;

    private final AtomicLong recebidas = new AtomicLong();
    private final AtomicLong rejeitadas = new AtomicLong();
    private final AtomicLong repetidas = new AtomicLong();

    public OrdemService(OrdemRepository ordens, NegocioRepository negocios, CarteiraClient carteira,
                        CotacoesClient cotacoes, LiquidacaoService liquidacao, TransactionTemplate tx,
                        @Value("${ordens.ativos}") List<String> ativos,
                        @Value("${ordens.banda-preco:0.10}") BigDecimal banda,
                        @Value("${ordens.timeout-lock-ms:5000}") long timeoutLock) {
        this.ordens = ordens;
        this.negocios = negocios;
        this.carteira = carteira;
        this.cotacoes = cotacoes;
        this.liquidacao = liquidacao;
        this.tx = tx;
        this.ativosPermitidos = new LinkedHashSet<>(ativos.stream().map(a -> a.trim().toUpperCase(Locale.ROOT)).toList());
        this.banda = banda;
        this.livros = new GerenciadorLivros(timeoutLock);
    }

    // =================================================================== criar

    public OrdemResponse criar(CriarOrdemRequest req, String chave) {
        recebidas.incrementAndGet();
        Optional<Ordem> existente = ordens.findByChaveIdempotencia(chave);
        if (existente.isPresent()) {
            repetidas.incrementAndGet();
            return OrdemResponse.de(existente.get());
        }

        String ticker = req.ticker().trim().toUpperCase(Locale.ROOT);
        TipoOrdem tipo = req.tipo() == null ? TipoOrdem.LIMITE : req.tipo();
        BigDecimal quantidade = exigirEscala(req.quantidade(), "quantidade");
        BigDecimal limite = definirPrecoLimite(ticker, req.lado(), tipo, req.preco());
        BigDecimal reserva = req.lado() == Lado.COMPRA
                ? quantidade.multiply(limite).setScale(ESCALA, RoundingMode.UP)
                : BigDecimal.ZERO;

        Ordem ordem = new Ordem(chave, req.contaId(), ticker, req.lado(), tipo, limite, quantidade, reserva);
        try {
            ordem = ordens.saveAndFlush(ordem);
        } catch (DataIntegrityViolationException corrida) {
            // Duas requisicoes com a mesma chave chegaram juntas: a constraint UNIQUE decide quem ganha.
            repetidas.incrementAndGet();
            return ordens.findByChaveIdempotencia(chave).map(OrdemResponse::de).orElseThrow(() -> corrida);
        }

        // ---- passo 2: reserva
        try {
            if (ordem.getLado() == Lado.COMPRA) {
                carteira.reservarSaldo(ordem.getContaId(), ordem.getId(), reserva);
            } else {
                carteira.reservarAtivo(ordem.getContaId(), ordem.getId(), ticker, quantidade);
            }
        } catch (CarteiraRecusouException e) {
            return rejeitar(ordem.getId(), e.getMessage(), false);
        } catch (CarteiraIndisponivelException e) {
            // Nao sabemos se a reserva aconteceu: liberamos (a liberacao e idempotente e segura).
            return rejeitar(ordem.getId(), "Carteira indisponivel, tente novamente", true);
        }

        // ---- passo 3: casamento (com o lock do ativo)
        final UUID id = ordem.getId();
        Resultado r = livros.comLivro(ticker, livro -> casar(id, livro));

        // ---- passos 4 e 5 (fora do lock)
        if (r.liberarRestante()) liberarRestante(r.ordem());
        liquidacao.liquidarEmParalelo(r.negocios());
        return OrdemResponse.de(r.ordem());
    }

    private record Resultado(Ordem ordem, List<UUID> negocios, boolean liberarRestante) { }

    /** Roda com o lock do livro: nenhuma outra ordem/cancelamento deste ativo acontece ao mesmo tempo. */
    private Resultado casar(UUID ordemId, LivroOfertas livro) {
        Ordem ordem = ordens.findById(ordemId).orElseThrow();
        long seq = livros.proximaSequencia();
        Oferta oferta = new Oferta(ordem.getId(), ordem.getContaId(), ordem.getLado(), ordem.getPrecoLimite(),
                ordem.getQuantidade(), ordem.getReservaTotal(), seq);

        // Ordem limitada que cruzaria com uma ordem oposta do proprio usuario deixaria o livro
        // "cruzado"; rejeitamos. Ordem a mercado nunca fica no livro: so pula as proprias ordens.
        if (ordem.getTipo() == TipoOrdem.LIMITE && livro.cruzariaComPropria(oferta)) {
            Ordem o = salvarStatus(ordemId, StatusOrdem.REJEITADA,
                    "Voce ja tem uma ordem oposta neste preco (auto-negociacao nao e permitida)");
            rejeitadas.incrementAndGet();
            return new Resultado(o, List.of(), true);
        }

        boolean permanece = ordem.getTipo() == TipoOrdem.LIMITE;
        List<Execucao> execucoes = livro.executar(oferta, permanece);
        try {
            return tx.execute(status -> persistirCasamento(ordemId, seq, execucoes, permanece));
        } catch (RuntimeException e) {
            // O livro em memoria ja mudou mas o banco nao: reconstruimos o livro a partir do banco.
            log.error("Falha ao gravar casamento da ordem {}; reconstruindo livro {}", ordemId, ordem.getTicker(), e);
            reconstruirLivro(ordem.getTicker());
            Ordem o = salvarStatus(ordemId, StatusOrdem.REJEITADA, "Erro interno ao registrar a ordem");
            return new Resultado(o, List.of(), true);
        }
    }

    private Resultado persistirCasamento(UUID ordemId, long seq, List<Execucao> execucoes, boolean permanece) {
        Ordem ordem = ordens.findById(ordemId).orElseThrow();
        ordem.setSequencia(seq);
        List<UUID> ids = new ArrayList<>();
        for (Execucao e : execucoes) {
            boolean souComprador = ordem.getLado() == Lado.COMPRA;
            UUID idContraparte = souComprador ? e.ordemVendaId() : e.ordemCompraId();
            Ordem contraparte = ordens.findById(idContraparte).orElseThrow();
            ordem.registrarExecucao(e.quantidade(), souComprador ? e.reservaConsumida() : BigDecimal.ZERO);
            contraparte.registrarExecucao(e.quantidade(), souComprador ? BigDecimal.ZERO : e.reservaConsumida());

            Negocio n = negocios.save(new Negocio(ordem.getTicker(), e.ordemCompraId(), e.ordemVendaId(),
                    e.compradorId(), e.vendedorId(), e.quantidade(), e.preco(), e.valor(), e.reservaConsumida()));
            ids.add(n.getId());
        }

        boolean liberar = false;
        if (ordem.quantidadeRestante().signum() > 0) {
            if (permanece) {
                if (execucoes.isEmpty()) {
                    ordem.mudarStatus(StatusOrdem.ABERTA, "Aguardando contraparte no livro");
                } else {
                    ordem.mudarStatus(StatusOrdem.PARCIAL, null);
                }
            } else {
                String msg = execucoes.isEmpty()
                        ? "Nenhuma contraparte disponivel no momento: nada executado"
                        : "Executado parcialmente; sem contraparte para o restante";
                ordem.mudarStatus(StatusOrdem.CANCELADA, msg);
                liberar = true;
            }
        } else {
            ordem.mudarStatus(StatusOrdem.EXECUTADA, "Executada em " + execucoes.size() + " negocio(s)");
        }
        return new Resultado(ordem, ids, liberar);
    }

    private BigDecimal definirPrecoLimite(String ticker, Lado lado, TipoOrdem tipo, BigDecimal preco) {
        if (!ativosPermitidos.contains(ticker)) {
            throw new OrdemInvalidaException("Ativo nao negociado: " + ticker);
        }
        Optional<BigDecimal> referencia = cotacoes.preco(ticker);
        if (tipo == TipoOrdem.MERCADO) {
            // Ordem a mercado = limite na borda da banda de preco + "executa ou cancela".
            BigDecimal ref = referencia.orElseThrow(() ->
                    new OrdemInvalidaException("Cotacao indisponivel; use uma ordem limitada"));
            BigDecimal fator = lado == Lado.COMPRA ? BigDecimal.ONE.add(banda) : BigDecimal.ONE.subtract(banda);
            return ref.multiply(fator).setScale(ESCALA, RoundingMode.DOWN);
        }
        if (preco == null) throw new OrdemInvalidaException("Informe o preco da ordem limitada");
        BigDecimal limite = exigirEscala(preco, "preco");
        referencia.ifPresent(ref -> {
            BigDecimal desvio = limite.subtract(ref).abs().divide(ref, 6, RoundingMode.HALF_UP);
            if (desvio.compareTo(banda) > 0) {
                throw new OrdemInvalidaException(String.format(
                        "Preco fora da banda de %s%% em torno da cotacao atual (%s USDT)",
                        banda.movePointRight(2).stripTrailingZeros().toPlainString(),
                        ref.stripTrailingZeros().toPlainString()));
            }
        });
        return limite;
    }

    private static BigDecimal exigirEscala(BigDecimal v, String campo) {
        if (v == null || v.signum() <= 0) throw new OrdemInvalidaException(campo + " deve ser maior que zero");
        if (v.stripTrailingZeros().scale() > ESCALA) {
            throw new OrdemInvalidaException(campo + " aceita no maximo 8 casas decimais");
        }
        return v.setScale(ESCALA, RoundingMode.UNNECESSARY);
    }

    // =================================================================== cancelar

    public OrdemResponse cancelar(UUID id, Long contaId) {
        Ordem ordem = ordens.findById(id).orElseThrow(() -> new OrdemNaoEncontradaException("Ordem nao encontrada"));
        if (contaId != null && !ordem.getContaId().equals(contaId)) {
            throw new OrdemNaoEncontradaException("Ordem nao encontrada");
        }
        if (!ordem.ativa()) throw new ConflitoException("A ordem nao esta aberta (status " + ordem.getStatus() + ")");

        // Com o lock do livro: ou o cancelamento acontece antes de um casamento, ou depois. Nunca no meio.
        Ordem cancelada = livros.comLivro(ordem.getTicker(), livro -> livro.cancelar(id)
                .map(o -> salvarStatus(id, StatusOrdem.CANCELADA, "Cancelada pelo usuario"))
                .orElse(null));
        if (cancelada == null) {
            throw new ConflitoException("A ordem acabou de ser executada e nao pode mais ser cancelada");
        }
        liberarRestante(cancelada);
        return OrdemResponse.de(cancelada);
    }

    // =================================================================== consultas

    public List<OrdemResponse> listar(Long contaId) {
        List<Ordem> lista = contaId == null
                ? ordens.findTop100ByOrderByCriadaEmDesc()
                : ordens.findTop100ByContaIdOrderByCriadaEmDesc(contaId);
        return lista.stream().map(OrdemResponse::de).toList();
    }

    public OrdemResponse buscar(UUID id) {
        return ordens.findById(id).map(OrdemResponse::de)
                .orElseThrow(() -> new OrdemNaoEncontradaException("Ordem nao encontrada: " + id));
    }

    public LivroResponse livro(String ticker) {
        String t = ticker.trim().toUpperCase(Locale.ROOT);
        LivroOfertas.Profundidade p = livros.comLivro(t, l -> l.profundidade(12));
        return new LivroResponse(t, cotacoes.preco(t).orElse(null), p.compras(), p.vendas());
    }

    public List<NegocioResponse> negocios(String ticker) {
        List<Negocio> lista = ticker == null || ticker.isBlank()
                ? negocios.findTop50ByOrderByCriadoEmDesc()
                : negocios.findTop50ByTickerOrderByCriadoEmDesc(ticker.trim().toUpperCase(Locale.ROOT));
        return lista.stream().map(NegocioResponse::de).toList();
    }

    public Set<String> ativos() {
        return ativosPermitidos;
    }

    public MetricasResponse metricas() {
        return new MetricasResponse(recebidas.get(), rejeitadas.get(), negocios.count(),
                negocios.countByStatus(StatusNegocio.PENDENTE_LIQUIDACAO), livros.ordensNosLivros(),
                livros.esperasPorLock(), repetidas.get());
    }

    // =================================================================== auxiliares

    private Ordem salvarStatus(UUID id, StatusOrdem status, String msg) {
        return tx.execute(s -> {
            Ordem o = ordens.findById(id).orElseThrow();
            o.mudarStatus(status, msg);
            return o;
        });
    }

    private OrdemResponse rejeitar(UUID id, String motivo, boolean liberar) {
        rejeitadas.incrementAndGet();
        Ordem o = salvarStatus(id, StatusOrdem.REJEITADA, motivo);
        if (liberar) liberarRestante(o);
        return OrdemResponse.de(o);
    }

    /** Devolve o que sobrou da reserva. Idempotente na carteira (uma liberacao por ordem). */
    private void liberarRestante(Ordem o) {
        try {
            if (o.getLado() == Lado.COMPRA && o.reservaRestante().signum() > 0) {
                carteira.liberarSaldo(o.getContaId(), o.getId(), o.reservaRestante());
            } else if (o.getLado() == Lado.VENDA && o.quantidadeRestante().signum() > 0) {
                carteira.liberarAtivo(o.getContaId(), o.getId(), o.getTicker(), o.quantidadeRestante());
            }
        } catch (RuntimeException e) {
            log.error("Nao foi possivel liberar a reserva da ordem {}: {}", o.getId(), e.getMessage());
        }
    }

    private void reconstruirLivro(String ticker) {
        LivroOfertas novo = new LivroOfertas();
        for (Ordem o : ordens.findByTickerAndStatusInOrderBySequenciaAsc(ticker, ATIVAS)) {
            novo.adicionar(new Oferta(o.getId(), o.getContaId(), o.getLado(), o.getPrecoLimite(),
                    o.quantidadeRestante(), o.reservaRestante(), o.getSequencia()));
        }
        livros.substituir(ticker, novo);
    }

    /** Ao subir: remonta os livros a partir das ordens abertas e resolve ordens interrompidas. */
    @EventListener(ApplicationReadyEvent.class)
    public void recuperar() {
        Map<String, LivroOfertas> porAtivo = new HashMap<>();
        long maiorSeq = 0;
        for (Ordem o : ordens.findByStatusInOrderBySequenciaAsc(ATIVAS)) {
            porAtivo.computeIfAbsent(o.getTicker(), t -> new LivroOfertas())
                    .adicionar(new Oferta(o.getId(), o.getContaId(), o.getLado(), o.getPrecoLimite(),
                            o.quantidadeRestante(), o.reservaRestante(), o.getSequencia()));
            maiorSeq = Math.max(maiorSeq, o.getSequencia() == null ? 0 : o.getSequencia());
        }
        porAtivo.forEach(livros::substituir);
        livros.ajustarSequencia(maiorSeq);

        for (Ordem o : ordens.findByStatus(StatusOrdem.PENDENTE)) {
            liberarRestante(o);
            salvarStatus(o.getId(), StatusOrdem.REJEITADA, "Interrompida por reinicio do servico");
        }
        log.info("Livros recuperados: {} ordens abertas em {} ativos", livros.ordensNosLivros(), porAtivo.size());
    }
}
