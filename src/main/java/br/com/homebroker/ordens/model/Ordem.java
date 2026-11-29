package br.com.homebroker.ordens.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "ordens")
public class Ordem {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, unique = true, updatable = false)
    private UUID uuid;
    @Column(name = "chave_idempotencia", nullable = false, unique = true, updatable = false)
    private String chaveIdempotencia;
    @Column(name = "conta_id", nullable = false)
    private Long contaId;
    @Column(nullable = false, length = 20)
    private String ticker;
    @Column(nullable = false)
    private Integer quantidade;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20)
    private TipoOrdem tipo;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20)
    private StatusOrdem status;
    @Column(precision = 19, scale = 8)
    private BigDecimal precoUnitario;
    @Column(precision = 19, scale = 2)
    private BigDecimal valorTotal;
    @Column(length = 500)
    private String mensagem;
    @Column(nullable = false)
    private LocalDateTime dataCriacao;

    protected Ordem() { }

    public Ordem(String chave, Long contaId, String ticker, Integer quantidade, TipoOrdem tipo) {
        this.uuid = UUID.randomUUID(); // Identificador interno unico.
        this.chaveIdempotencia = chave;
        this.contaId = contaId;
        this.ticker = ticker;
        this.quantidade = quantidade;
        this.tipo = tipo;
        this.status = StatusOrdem.PENDENTE;
        this.dataCriacao = LocalDateTime.now();
    }
    public void registrarPreco(BigDecimal preco) {
        this.precoUnitario = preco;
        this.valorTotal = preco.multiply(BigDecimal.valueOf(quantidade));
    }
    public void marcarExecutada() { this.status = StatusOrdem.EXECUTADA; this.mensagem = "Movimentacao confirmada pela carteira."; }
    public void marcarFalha(String motivo) { this.status = StatusOrdem.FALHA; this.mensagem = motivo; }
    public void atualizarMensagem(String texto) { this.mensagem = texto; }
    public Long getId() { return id; }
    public UUID getUuid() { return uuid; }
    public String getChaveIdempotencia() { return chaveIdempotencia; }
    public Long getContaId() { return contaId; }
    public String getTicker() { return ticker; }
    public Integer getQuantidade() { return quantidade; }
    public TipoOrdem getTipo() { return tipo; }
    public StatusOrdem getStatus() { return status; }
    public BigDecimal getPrecoUnitario() { return precoUnitario; }
    public BigDecimal getValorTotal() { return valorTotal; }
    public String getMensagem() { return mensagem; }
    public LocalDateTime getDataCriacao() { return dataCriacao; }
}
