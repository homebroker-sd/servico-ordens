package br.com.homebroker.ordens.livro;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * Livro de ofertas (order book) de UM ativo, com prioridade preco-tempo.
 *
 *  - Compras ordenadas do maior para o menor preco; vendas do menor para o maior.
 *  - No mesmo preco, quem chegou primeiro e atendido primeiro (fila FIFO).
 *  - Uma ordem de compra so executa contra uma ordem de VENDA existente de OUTRO usuario,
 *    e vice-versa. O sistema nunca e contraparte: nada "vem do alem".
 *  - O negocio sai pelo preco da ordem que ja estava no livro (a mais antiga).
 *
 * NAO e thread-safe de proposito: quem usa ({@code GerenciadorLivros}) segura um lock por ativo
 * durante cada operacao. Assim o casamento de uma ordem e atomico em relacao a outras ordens e
 * cancelamentos do mesmo ativo, enquanto ativos diferentes casam em paralelo.
 */
public class LivroOfertas {

    public static final int ESCALA = 8;

    public enum Lado { COMPRA, VENDA }

    /** Ordem viva no livro. quantidadeRestante e reservaRestante mudam a cada execucao. */
    public static final class Oferta {
        final UUID ordemId;
        final long contaId;
        final Lado lado;
        final BigDecimal preco;
        final long sequencia;
        BigDecimal quantidadeRestante;
        /** So para compras: quanto ainda resta do dinheiro reservado na carteira. */
        BigDecimal reservaRestante;

        public Oferta(UUID ordemId, long contaId, Lado lado, BigDecimal preco, BigDecimal quantidadeRestante,
                      BigDecimal reservaRestante, long sequencia) {
            this.ordemId = ordemId;
            this.contaId = contaId;
            this.lado = lado;
            this.preco = preco;
            this.quantidadeRestante = quantidadeRestante;
            this.reservaRestante = reservaRestante == null ? BigDecimal.ZERO : reservaRestante;
            this.sequencia = sequencia;
        }

        public UUID ordemId() { return ordemId; }
        public long contaId() { return contaId; }
        public BigDecimal quantidadeRestante() { return quantidadeRestante; }
        public BigDecimal reservaRestante() { return reservaRestante; }
    }

    /** Um negocio fechado. reservaConsumida sai da reserva do comprador; valor vai para o vendedor. */
    public record Execucao(UUID ordemCompraId, UUID ordemVendaId, long compradorId, long vendedorId,
                           BigDecimal quantidade, BigDecimal preco, BigDecimal valor, BigDecimal reservaConsumida) { }

    public record Nivel(BigDecimal preco, BigDecimal quantidade, int ordens) { }

    public record Profundidade(List<Nivel> compras, List<Nivel> vendas) { }

    private final NavigableMap<BigDecimal, ArrayDeque<Oferta>> compras = new TreeMap<>(Comparator.reverseOrder());
    private final NavigableMap<BigDecimal, ArrayDeque<Oferta>> vendas = new TreeMap<>();
    private final Map<UUID, Oferta> porId = new HashMap<>();

    /**
     * Tenta casar a oferta com o lado oposto. Se sobrar quantidade e {@code permanecer} for true
     * (ordem limitada), o restante fica no livro; senao (ordem a mercado), o restante e descartado
     * e quem chamou deve cancelar/liberar a reserva.
     */
    public List<Execucao> executar(Oferta nova, boolean permanecer) {
        List<Execucao> execucoes = new ArrayList<>();
        NavigableMap<BigDecimal, ArrayDeque<Oferta>> oposto = nova.lado == Lado.COMPRA ? vendas : compras;

        Iterator<Map.Entry<BigDecimal, ArrayDeque<Oferta>>> niveis = oposto.entrySet().iterator();
        while (nova.quantidadeRestante.signum() > 0 && niveis.hasNext()) {
            Map.Entry<BigDecimal, ArrayDeque<Oferta>> nivel = niveis.next();
            if (!cruza(nova, nivel.getKey())) break;

            Iterator<Oferta> fila = nivel.getValue().iterator();
            while (nova.quantidadeRestante.signum() > 0 && fila.hasNext()) {
                Oferta existente = fila.next();
                if (existente.contaId == nova.contaId) continue; // nao negocia consigo mesmo

                BigDecimal qtd = nova.quantidadeRestante.min(existente.quantidadeRestante);
                BigDecimal preco = existente.preco;
                Oferta compra = nova.lado == Lado.COMPRA ? nova : existente;
                Oferta venda = nova.lado == Lado.COMPRA ? existente : nova;

                BigDecimal valor = qtd.multiply(preco).setScale(ESCALA, RoundingMode.DOWN);
                BigDecimal reservaConsumida = consumirReserva(compra, qtd, valor);
                compra.quantidadeRestante = compra.quantidadeRestante.subtract(qtd);
                venda.quantidadeRestante = venda.quantidadeRestante.subtract(qtd);

                execucoes.add(new Execucao(compra.ordemId, venda.ordemId, compra.contaId, venda.contaId,
                        qtd, preco, valor, reservaConsumida));

                if (existente.quantidadeRestante.signum() == 0) {
                    fila.remove();
                    porId.remove(existente.ordemId);
                }
            }
            if (nivel.getValue().isEmpty()) niveis.remove();
        }

        if (nova.quantidadeRestante.signum() > 0 && permanecer) {
            adicionar(nova);
        }
        return execucoes;
    }

    /**
     * Quanto da reserva do comprador este negocio consome. A reserva foi calculada com o preco
     * limite (arredondado para cima). Execucoes parciais consomem qtd x limite (para baixo) e a
     * ultima consome todo o restante; assim a soma fecha exatamente com o total reservado.
     */
    private static BigDecimal consumirReserva(Oferta compra, BigDecimal qtd, BigDecimal valor) {
        BigDecimal consumida;
        if (qtd.compareTo(compra.quantidadeRestante) == 0) {
            consumida = compra.reservaRestante;
        } else {
            consumida = qtd.multiply(compra.preco).setScale(ESCALA, RoundingMode.DOWN)
                    .min(compra.reservaRestante);
        }
        if (consumida.compareTo(valor) < 0) {
            throw new IllegalStateException("Reserva do comprador insuficiente para o negocio");
        }
        compra.reservaRestante = compra.reservaRestante.subtract(consumida);
        return consumida;
    }

    /** true se a oferta cruzaria com uma ordem oposta do PROPRIO usuario (auto-negociacao). */
    public boolean cruzariaComPropria(Oferta nova) {
        NavigableMap<BigDecimal, ArrayDeque<Oferta>> oposto = nova.lado == Lado.COMPRA ? vendas : compras;
        for (Map.Entry<BigDecimal, ArrayDeque<Oferta>> nivel : oposto.entrySet()) {
            if (!cruza(nova, nivel.getKey())) return false;
            for (Oferta o : nivel.getValue()) {
                if (o.contaId == nova.contaId) return true;
            }
        }
        return false;
    }

    private static boolean cruza(Oferta nova, BigDecimal precoExistente) {
        return nova.lado == Lado.COMPRA
                ? nova.preco.compareTo(precoExistente) >= 0
                : nova.preco.compareTo(precoExistente) <= 0;
    }

    /** Coloca a oferta no livro sem tentar casar (usado tambem para reconstruir o livro do banco). */
    public void adicionar(Oferta oferta) {
        NavigableMap<BigDecimal, ArrayDeque<Oferta>> lado = oferta.lado == Lado.COMPRA ? compras : vendas;
        lado.computeIfAbsent(oferta.preco, p -> new ArrayDeque<>()).addLast(oferta);
        porId.put(oferta.ordemId, oferta);
    }

    public Optional<Oferta> cancelar(UUID ordemId) {
        Oferta oferta = porId.remove(ordemId);
        if (oferta == null) return Optional.empty();
        NavigableMap<BigDecimal, ArrayDeque<Oferta>> lado = oferta.lado == Lado.COMPRA ? compras : vendas;
        ArrayDeque<Oferta> fila = lado.get(oferta.preco);
        fila.remove(oferta);
        if (fila.isEmpty()) lado.remove(oferta.preco);
        return Optional.of(oferta);
    }

    public Optional<Oferta> buscar(UUID ordemId) {
        return Optional.ofNullable(porId.get(ordemId));
    }

    public Profundidade profundidade(int niveis) {
        return new Profundidade(agregar(compras, niveis), agregar(vendas, niveis));
    }

    private static List<Nivel> agregar(NavigableMap<BigDecimal, ArrayDeque<Oferta>> lado, int limite) {
        List<Nivel> r = new ArrayList<>();
        for (Map.Entry<BigDecimal, ArrayDeque<Oferta>> e : lado.entrySet()) {
            if (r.size() >= limite) break;
            BigDecimal total = BigDecimal.ZERO;
            for (Oferta o : e.getValue()) total = total.add(o.quantidadeRestante);
            r.add(new Nivel(e.getKey(), total.stripTrailingZeros(), e.getValue().size()));
        }
        return r;
    }

    public Optional<BigDecimal> melhorCompra() {
        return compras.isEmpty() ? Optional.empty() : Optional.of(compras.firstKey());
    }

    public Optional<BigDecimal> melhorVenda() {
        return vendas.isEmpty() ? Optional.empty() : Optional.of(vendas.firstKey());
    }

    public int tamanho() {
        return porId.size();
    }
}
