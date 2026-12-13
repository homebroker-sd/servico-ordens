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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * Fluxo de uma ordem:
 *
 *  1. Idempotencia: a mesma Idempotency-Key devolve a mesma ordem (clique duplo, reenvio).
 *  2. Reserva na carteira: compra bloqueia quantidade x preco limite em USDT; venda bloqueia o ativo.
 *     Quem nao tem saldo/ativo e rejeitado aqui.
 *  3. Casamento no livro do ativo, com o lock do ativo. A compra so executa contra vendas de OUTROS
 *     usuarios que ja estao no livro. Sem vendedor, a ordem fica aberta esperando.
 *  4. Liquidacao (fora do lock, em outra thread): a carteira transfere dinheiro e ativo.
 *  5. Ordem cancelada ou a mercado sem contraparte suficiente devolve o que sobrou da reserva.
 */
@Service
public class OrdemService {

    private static final int ESCALA = 8;
    private static final List<StatusOrdem> ATIVAS = List.of(StatusOrdem.ABERTA, StatusOrdem.PARCIAL);

    private final OrdemRepository ordens;
    private final NegocioRepository negocios;
    private final CarteiraClient carteira;
    private final CotacoesClient cotacoes;
    private final LiquidacaoService liquidacao;
    private final TransactionTemplate tx;
    private final GerenciadorLivros livros = new GerenciadorLivros(5000);
    private final Set<String> ativos;
    private final BigDecimal banda;

    public OrdemService(OrdemRepository ordens, NegocioRepository negocios, CarteiraClient carteira,
                        CotacoesClient cotacoes, LiquidacaoService liquidacao, TransactionTemplate tx,
                        @Value("${ordens.ativos}") List<String> ativos,
                        @Value("${ordens.banda-preco:0.10}") BigDecimal banda) {
        this.ordens = ordens;
        this.negocios = negocios;
        this.carteira = carteira;
        this.cotacoes = cotacoes;
        this.liquidacao = liquidacao;
        this.tx = tx;
        this.ativos = new LinkedHashSet<>(ativos);
        this.banda = banda;
    }

    // ------------------------------------------------------------------ criar

    public OrdemResponse criar(CriarOrdemRequest req, String chave) {
        Optional<Ordem> existente = ordens.findByChaveIdempotencia(chave);
        if (existente.isPresent()) return OrdemResponse.de(existente.get());

        String ticker = req.ticker().trim().toUpperCase(Locale.ROOT);
        if (!ativos.contains(ticker)) throw new OrdemInvalidaException("Ativo nao negociado: " + ticker);
        TipoOrdem tipo = req.tipo() == null ? TipoOrdem.LIMITE : req.tipo();
        BigDecimal quantidade = validar(req.quantidade(), "quantidade");
        BigDecimal limite = precoLimite(ticker, req.lado(), tipo, req.preco());
        BigDecimal reserva = req.lado() == Lado.COMPRA
                ? quantidade.multiply(limite).setScale(ESCALA, RoundingMode.UP)
                : BigDecimal.ZERO;

        Ordem ordem = new Ordem(chave, req.contaId(), ticker, req.lado(), tipo, limite, quantidade, reserva);
        try {
            ordem = ordens.saveAndFlush(ordem);
        } catch (DataIntegrityViolationException corrida) {
            // Duas requisicoes com a mesma chave ao mesmo tempo: a constraint UNIQUE decide quem ganha.
            return ordens.findByChaveIdempotencia(chave).map(OrdemResponse::de).orElseThrow(() -> corrida);
        }

        // 2) reserva
        try {
            if (ordem.getLado() == Lado.COMPRA) {
                carteira.reservarSaldo(ordem.getContaId(), ordem.getId(), reserva);
            } else {
                carteira.reservarAtivo(ordem.getContaId(), ordem.getId(), ticker, quantidade);
            }
        } catch (CarteiraRecusouException e) {
            return OrdemResponse.de(salvarStatus(ordem.getId(), StatusOrdem.REJEITADA, e.getMessage()));
        } catch (CarteiraIndisponivelException e) {
            Ordem o = salvarStatus(ordem.getId(), StatusOrdem.REJEITADA, "Carteira indisponivel, tente novamente");
            liberarRestante(o); // nao sabemos se a reserva aconteceu; liberar e seguro (idempotente)
            return OrdemResponse.de(o);
        }

        // 3) casamento, com o lock do ativo
        UUID id = ordem.getId();
        Resultado r = livros.comLivro(ticker, livro -> casar(id, livro));

        // 4) e 5) fora do lock
        if (r.ordem().getStatus() == StatusOrdem.CANCELADA) liberarRestante(r.ordem());
        liquidacao.liquidarEmParalelo(r.negocios());
        return OrdemResponse.de(r.ordem());
    }

    private record Resultado(Ordem ordem, List<UUID> negocios) { }

    /** Roda com o lock do livro: nenhuma outra ordem ou cancelamento deste ativo acontece ao mesmo tempo. */
    private Resultado casar(UUID ordemId, LivroOfertas livro) {
        return tx.execute(status -> {
            Ordem ordem = ordens.findById(ordemId).orElseThrow();
            ordem.setSequencia(livros.proximaSequencia());
            Oferta oferta = new Oferta(ordem.getId(), ordem.getContaId(), ordem.getLado(), ordem.getPrecoLimite(),
                    ordem.getQuantidade(), ordem.getReservaTotal(), ordem.getSequencia());

            boolean limitada = ordem.getTipo() == TipoOrdem.LIMITE;
            List<Execucao> execucoes = livro.executar(oferta, limitada);

            List<UUID> ids = new ArrayList<>();
            boolean souComprador = ordem.getLado() == Lado.COMPRA;
            for (Execucao e : execucoes) {
                Ordem contraparte = ordens.findById(souComprador ? e.ordemVendaId() : e.ordemCompraId()).orElseThrow();
                ordem.registrarExecucao(e.quantidade(), souComprador ? e.reservaConsumida() : BigDecimal.ZERO);
                contraparte.registrarExecucao(e.quantidade(), souComprador ? BigDecimal.ZERO : e.reservaConsumida());
                Negocio n = negocios.save(new Negocio(ordem.getTicker(), e.ordemCompraId(), e.ordemVendaId(),
                        e.compradorId(), e.vendedorId(), e.quantidade(), e.preco(), e.valor(), e.reservaConsumida()));
                ids.add(n.getId());
            }

            if (ordem.quantidadeRestante().signum() == 0) {
                ordem.mudarStatus(StatusOrdem.EXECUTADA, "Executada");
            } else if (!limitada) {
                ordem.mudarStatus(StatusOrdem.CANCELADA, execucoes.isEmpty()
                        ? "Nenhuma contraparte disponivel" : "Executada parcialmente; restante cancelado");
            } else if (execucoes.isEmpty()) {
                ordem.mudarStatus(StatusOrdem.ABERTA, "Aguardando contraparte");
            }
            return new Resultado(ordem, ids);
        });
    }

    private BigDecimal precoLimite(String ticker, Lado lado, TipoOrdem tipo, BigDecimal preco) {
        Optional<BigDecimal> cotacao = cotacoes.preco(ticker);
        if (tipo == TipoOrdem.MERCADO) {
            // A mercado = limite a 10% da cotacao; o que nao executar agora e cancelado.
            BigDecimal ref = cotacao.orElseThrow(() -> new OrdemInvalidaException("Cotacao indisponivel"));
            BigDecimal fator = lado == Lado.COMPRA ? BigDecimal.ONE.add(banda) : BigDecimal.ONE.subtract(banda);
            return ref.multiply(fator).setScale(ESCALA, RoundingMode.DOWN);
        }
        if (preco == null) throw new OrdemInvalidaException("Informe o preco da ordem limitada");
        BigDecimal limite = validar(preco, "preco");
        cotacao.ifPresent(ref -> {
            BigDecimal desvio = limite.subtract(ref).abs().divide(ref, 6, RoundingMode.HALF_UP);
            if (desvio.compareTo(banda) > 0) {
                throw new OrdemInvalidaException("Preco fora da banda de 10% da cotacao atual ("
                        + ref.setScale(2, RoundingMode.HALF_UP) + " USDT)");
            }
        });
        return limite;
    }

    private static BigDecimal validar(BigDecimal v, String campo) {
        if (v == null || v.signum() <= 0) throw new OrdemInvalidaException(campo + " deve ser maior que zero");
        if (v.stripTrailingZeros().scale() > ESCALA) {
            throw new OrdemInvalidaException(campo + " aceita no maximo 8 casas decimais");
        }
        return v.setScale(ESCALA, RoundingMode.UNNECESSARY);
    }

    // ------------------------------------------------------------------ cancelar

    public OrdemResponse cancelar(UUID id, Long contaId) {
        Ordem ordem = ordens.findById(id).orElseThrow(() -> new OrdemNaoEncontradaException("Ordem nao encontrada"));
        if (contaId != null && !ordem.getContaId().equals(contaId)) {
            throw new OrdemNaoEncontradaException("Ordem nao encontrada");
        }
        if (!ordem.ativa()) throw new ConflitoException("A ordem nao esta aberta");

        // Mesmo lock do casamento: o cancelamento acontece antes ou depois de um negocio, nunca no meio.
        Ordem cancelada = livros.comLivro(ordem.getTicker(), livro -> livro.cancelar(id)
                .map(o -> salvarStatus(id, StatusOrdem.CANCELADA, "Cancelada pelo usuario"))
                .orElse(null));
        if (cancelada == null) throw new ConflitoException("A ordem acabou de ser executada");
        liberarRestante(cancelada);
        return OrdemResponse.de(cancelada);
    }

    // ------------------------------------------------------------------ consultas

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
        return ativos;
    }

    public MetricasResponse metricas() {
        return new MetricasResponse(negocios.count(), negocios.countByStatus(StatusNegocio.PENDENTE_LIQUIDACAO),
                livros.esperasPorLock());
    }

    // ------------------------------------------------------------------ auxiliares

    private Ordem salvarStatus(UUID id, StatusOrdem status, String msg) {
        return tx.execute(s -> {
            Ordem o = ordens.findById(id).orElseThrow();
            o.mudarStatus(status, msg);
            return o;
        });
    }

    /** Devolve o que sobrou da reserva (a carteira aceita uma liberacao por ordem). */
    private void liberarRestante(Ordem o) {
        try {
            if (o.getLado() == Lado.COMPRA && o.reservaRestante().signum() > 0) {
                carteira.liberarSaldo(o.getContaId(), o.getId(), o.reservaRestante());
            } else if (o.getLado() == Lado.VENDA && o.quantidadeRestante().signum() > 0) {
                carteira.liberarAtivo(o.getContaId(), o.getId(), o.getTicker(), o.quantidadeRestante());
            }
        } catch (RuntimeException ignorada) {
            // a reserva fica presa ate a ordem ser cancelada de novo; aceitavel para o projeto
        }
    }

    /** Ao subir o servico: recoloca no livro as ordens que estavam abertas no banco. */
    @EventListener(ApplicationReadyEvent.class)
    public void recuperarLivros() {
        for (Ordem o : ordens.findByStatusInOrderBySequenciaAsc(ATIVAS)) {
            livros.ajustarSequencia(o.getSequencia());
            livros.comLivro(o.getTicker(), livro -> {
                livro.adicionar(new Oferta(o.getId(), o.getContaId(), o.getLado(), o.getPrecoLimite(),
                        o.quantidadeRestante(), o.reservaRestante(), o.getSequencia()));
                return null;
            });
        }
        for (Ordem o : ordens.findByStatus(StatusOrdem.PENDENTE)) {
            liberarRestante(o);
            salvarStatus(o.getId(), StatusOrdem.REJEITADA, "Interrompida por reinicio do servico");
        }
    }
}
