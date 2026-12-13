package br.com.homebroker.ordens.model;

import br.com.homebroker.ordens.livro.LivroOfertas.Lado;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ordens", indexes = {
        @Index(name = "idx_ordens_conta", columnList = "contaId"),
        @Index(name = "idx_ordens_status", columnList = "status")
})
public class Ordem {

    @Id
    private UUID id;

    @Column(nullable = false, unique = true, updatable = false, length = 100)
    private String chaveIdempotencia;

    @Column(nullable = false)
    private Long contaId;

    @Column(nullable = false, length = 20)
    private String ticker;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Lado lado;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private TipoOrdem tipo;

    @Column(nullable = false, precision = 30, scale = 8)
    private BigDecimal precoLimite;

    @Column(nullable = false, precision = 30, scale = 8)
    private BigDecimal quantidade;

    @Column(nullable = false, precision = 30, scale = 8)
    private BigDecimal quantidadeExecutada = BigDecimal.ZERO;

    /** Compra: dinheiro reservado na carteira (quantidade x limite). Venda: zero. */
    @Column(nullable = false, precision = 30, scale = 8)
    private BigDecimal reservaTotal = BigDecimal.ZERO;

    @Column(nullable = false, precision = 30, scale = 8)
    private BigDecimal reservaConsumida = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private StatusOrdem status = StatusOrdem.PENDENTE;

    @Column(length = 300)
    private String mensagem;

    /** Prioridade de tempo no livro. */
    private Long sequencia;

    @Column(nullable = false)
    private Instant criadaEm;

    @Column(nullable = false)
    private Instant atualizadaEm;

    @Version
    private Long versao;

    protected Ordem() { }

    public Ordem(String chave, Long contaId, String ticker, Lado lado, TipoOrdem tipo,
                 BigDecimal precoLimite, BigDecimal quantidade, BigDecimal reservaTotal) {
        this.id = UUID.randomUUID();
        this.chaveIdempotencia = chave;
        this.contaId = contaId;
        this.ticker = ticker;
        this.lado = lado;
        this.tipo = tipo;
        this.precoLimite = precoLimite;
        this.quantidade = quantidade;
        this.reservaTotal = reservaTotal;
        this.criadaEm = Instant.now();
        this.atualizadaEm = criadaEm;
    }

    public BigDecimal quantidadeRestante() {
        return quantidade.subtract(quantidadeExecutada);
    }

    public BigDecimal reservaRestante() {
        return reservaTotal.subtract(reservaConsumida);
    }

    public boolean ativa() {
        return status == StatusOrdem.ABERTA || status == StatusOrdem.PARCIAL;
    }

    public void registrarExecucao(BigDecimal qtd, BigDecimal consumida) {
        quantidadeExecutada = quantidadeExecutada.add(qtd);
        reservaConsumida = reservaConsumida.add(consumida);
        if (quantidadeRestante().signum() == 0) {
            status = StatusOrdem.EXECUTADA;
            mensagem = "Executada";
        } else {
            status = StatusOrdem.PARCIAL;
            mensagem = "Executada parcialmente; restante aguardando contraparte";
        }
        tocar();
    }

    public void mudarStatus(StatusOrdem novo, String msg) {
        status = novo;
        if (msg != null) mensagem = msg;
        tocar();
    }

    private void tocar() {
        atualizadaEm = Instant.now();
    }

    public UUID getId() { return id; }
    public String getChaveIdempotencia() { return chaveIdempotencia; }
    public Long getContaId() { return contaId; }
    public String getTicker() { return ticker; }
    public Lado getLado() { return lado; }
    public TipoOrdem getTipo() { return tipo; }
    public BigDecimal getPrecoLimite() { return precoLimite; }
    public BigDecimal getQuantidade() { return quantidade; }
    public BigDecimal getQuantidadeExecutada() { return quantidadeExecutada; }
    public BigDecimal getReservaTotal() { return reservaTotal; }
    public BigDecimal getReservaConsumida() { return reservaConsumida; }
    public StatusOrdem getStatus() { return status; }
    public String getMensagem() { return mensagem; }
    public Long getSequencia() { return sequencia; }
    public void setSequencia(Long sequencia) { this.sequencia = sequencia; }
    public Instant getCriadaEm() { return criadaEm; }
    public Instant getAtualizadaEm() { return atualizadaEm; }
}
