package br.com.homebroker.ordens.model;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Um negocio fechado entre uma ordem de compra e uma de venda de usuarios diferentes. */
@Entity
@Table(name = "negocios", indexes = {
        @Index(name = "idx_negocios_status", columnList = "status"),
        @Index(name = "idx_negocios_ticker", columnList = "ticker")
})
public class Negocio {

    @Id
    private UUID id;

    @Column(nullable = false, length = 20)
    private String ticker;

    @Column(nullable = false)
    private UUID ordemCompraId;

    @Column(nullable = false)
    private UUID ordemVendaId;

    @Column(nullable = false)
    private Long compradorId;

    @Column(nullable = false)
    private Long vendedorId;

    @Column(nullable = false, precision = 30, scale = 8)
    private BigDecimal quantidade;

    @Column(nullable = false, precision = 30, scale = 8)
    private BigDecimal preco;

    @Column(nullable = false, precision = 30, scale = 8)
    private BigDecimal valor;

    @Column(nullable = false, precision = 30, scale = 8)
    private BigDecimal reservaConsumida;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private StatusNegocio status = StatusNegocio.PENDENTE_LIQUIDACAO;

    private int tentativas;

    @Column(length = 300)
    private String ultimoErro;

    @Column(nullable = false)
    private Instant criadoEm;

    private Instant liquidadoEm;

    protected Negocio() { }

    public Negocio(String ticker, UUID ordemCompraId, UUID ordemVendaId, Long compradorId, Long vendedorId,
                   BigDecimal quantidade, BigDecimal preco, BigDecimal valor, BigDecimal reservaConsumida) {
        this.id = UUID.randomUUID();
        this.ticker = ticker;
        this.ordemCompraId = ordemCompraId;
        this.ordemVendaId = ordemVendaId;
        this.compradorId = compradorId;
        this.vendedorId = vendedorId;
        this.quantidade = quantidade;
        this.preco = preco;
        this.valor = valor;
        this.reservaConsumida = reservaConsumida;
        this.criadoEm = Instant.now();
    }

    public void marcarLiquidado() {
        status = StatusNegocio.LIQUIDADO;
        liquidadoEm = Instant.now();
        ultimoErro = null;
    }

    public void registrarFalha(String erro) {
        tentativas++;
        ultimoErro = erro == null ? null : erro.substring(0, Math.min(erro.length(), 300));
    }

    public UUID getId() { return id; }
    public String getTicker() { return ticker; }
    public UUID getOrdemCompraId() { return ordemCompraId; }
    public UUID getOrdemVendaId() { return ordemVendaId; }
    public Long getCompradorId() { return compradorId; }
    public Long getVendedorId() { return vendedorId; }
    public BigDecimal getQuantidade() { return quantidade; }
    public BigDecimal getPreco() { return preco; }
    public BigDecimal getValor() { return valor; }
    public BigDecimal getReservaConsumida() { return reservaConsumida; }
    public StatusNegocio getStatus() { return status; }
    public int getTentativas() { return tentativas; }
    public String getUltimoErro() { return ultimoErro; }
    public Instant getCriadoEm() { return criadoEm; }
    public Instant getLiquidadoEm() { return liquidadoEm; }
}
