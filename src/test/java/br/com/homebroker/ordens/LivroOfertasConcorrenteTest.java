package br.com.homebroker.ordens;

import br.com.homebroker.ordens.livro.GerenciadorLivros;
import br.com.homebroker.ordens.livro.LivroOfertas;
import br.com.homebroker.ordens.livro.LivroOfertas.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Testes do motor de casamento sem Spring nem banco. */
class LivroOfertasConcorrenteTest {

    private static BigDecimal bd(String v) { return new BigDecimal(v); }

    private static Oferta compra(long conta, String preco, String qtd, long seq) {
        BigDecimal reserva = bd(qtd).multiply(bd(preco)).setScale(8, RoundingMode.UP);
        return new Oferta(UUID.randomUUID(), conta, Lado.COMPRA, bd(preco), bd(qtd), reserva, seq);
    }

    private static Oferta venda(long conta, String preco, String qtd, long seq) {
        return new Oferta(UUID.randomUUID(), conta, Lado.VENDA, bd(preco), bd(qtd), null, seq);
    }

    @Test
    void compraSemVendedorNaoExecuta() {
        LivroOfertas livro = new LivroOfertas();
        List<Execucao> ex = livro.executar(compra(1, "100", "1", 1), true);
        assertTrue(ex.isEmpty(), "nao pode haver negocio sem vendedor");
        assertEquals(1, livro.tamanho());
    }

    @Test
    void respeitaPrecoETempoENegociaPeloPrecoDoLivro() {
        LivroOfertas livro = new LivroOfertas();
        Oferta v1 = venda(2, "101", "1", 1);
        Oferta v2 = venda(3, "100", "1", 2);
        Oferta v3 = venda(4, "100", "1", 3);
        livro.executar(v1, true);
        livro.executar(v2, true);
        livro.executar(v3, true);

        List<Execucao> ex = livro.executar(compra(1, "102", "2.5", 4), true);
        assertEquals(3, ex.size());
        assertEquals(v2.ordemId(), ex.get(0).ordemVendaId()); // menor preco e mais antigo primeiro
        assertEquals(v3.ordemId(), ex.get(1).ordemVendaId());
        assertEquals(v1.ordemId(), ex.get(2).ordemVendaId());
        assertEquals(0, bd("100").compareTo(ex.get(0).preco())); // preco de quem estava no livro
        assertEquals(0, bd("0.5").compareTo(ex.get(2).quantidade()));
        // reserva total = 2.5 x 102 = 255; soma do consumido tem que fechar exatamente
        BigDecimal consumido = ex.stream().map(Execucao::reservaConsumida).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal valor = ex.stream().map(Execucao::valor).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, bd("255").compareTo(consumido));
        assertEquals(0, bd("250.5").compareTo(valor)); // 100 + 100 + 0.5 x 101; troco de 4.5
    }

    @Test
    void naoNegociaConsigoMesmo() {
        LivroOfertas livro = new LivroOfertas();
        livro.executar(venda(1, "100", "1", 1), true);
        Oferta c = compra(1, "100", "1", 2);
        assertTrue(livro.cruzariaComPropria(c));
        assertTrue(livro.executar(c, true).isEmpty());
    }

    /**
     * Carteira falsa em memoria: o lock por conta faz o papel do servico de carteira.
     * Sobe 64 threads x 300 ordens aleatorias em 3 ativos e confere as invariantes no final.
     */
    @Test
    void estresseConservaDinheiroEAtivos() throws Exception {
        int contas = 20, threads = 64, ordensPorThread = 300;
        String[] tickers = {"BTC", "ETH", "SOL"};

        Map<Long, BigDecimal[]> caixa = new ConcurrentHashMap<>();          // [livre, reservado]
        Map<String, BigDecimal[]> ativos = new ConcurrentHashMap<>();      // conta:ticker -> [livre, reservado]
        for (long c = 1; c <= contas; c++) {
            caixa.put(c, new BigDecimal[]{bd("100000"), BigDecimal.ZERO});
            for (String t : tickers) ativos.put(c + ":" + t, new BigDecimal[]{bd("50"), BigDecimal.ZERO});
        }
        BigDecimal caixaInicial = soma(caixa.values());
        Map<String, BigDecimal> ativosIniciais = new HashMap<>();
        for (String t : tickers) ativosIniciais.put(t, somaTicker(ativos, t));

        GerenciadorLivros ger = new GerenciadorLivros(10_000);
        AtomicInteger negocios = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch largada = new CountDownLatch(1);
        List<Future<?>> fs = new ArrayList<>();

        for (int th = 0; th < threads; th++) {
            fs.add(pool.submit(() -> {
                ThreadLocalRandom r = ThreadLocalRandom.current();
                largada.await();
                for (int i = 0; i < ordensPorThread; i++) {
                    long conta = r.nextLong(1, contas + 1);
                    String ticker = tickers[r.nextInt(tickers.length)];
                    boolean ehCompra = r.nextBoolean();
                    BigDecimal preco = BigDecimal.valueOf(r.nextInt(95, 106)).add(bd("0.123"));
                    BigDecimal qtd = BigDecimal.valueOf(r.nextInt(1, 300)).movePointLeft(2);

                    // 1) reserva (como a carteira faria)
                    BigDecimal reserva = qtd.multiply(preco).setScale(8, RoundingMode.UP);
                    if (ehCompra) {
                        BigDecimal[] cx = caixa.get(conta);
                        synchronized (cx) {
                            if (cx[0].compareTo(reserva) < 0) continue;
                            cx[0] = cx[0].subtract(reserva); cx[1] = cx[1].add(reserva);
                        }
                    } else {
                        BigDecimal[] at = ativos.get(conta + ":" + ticker);
                        synchronized (at) {
                            if (at[0].compareTo(qtd) < 0) continue;
                            at[0] = at[0].subtract(qtd); at[1] = at[1].add(qtd);
                        }
                    }

                    // 2) casamento com lock do ativo
                    Oferta o = new Oferta(UUID.randomUUID(), conta, ehCompra ? Lado.COMPRA : Lado.VENDA,
                            preco, qtd, ehCompra ? reserva : null, ger.proximaSequencia());
                    boolean aMercado = r.nextInt(5) == 0;
                    List<Execucao> ex = ger.comLivro(ticker, livro -> livro.executar(o, !aMercado));

                    // 3) liquida cada negocio (travando as duas contas em ordem crescente)
                    for (Execucao e : ex) {
                        liquidar(e, ticker, caixa, ativos);
                        negocios.incrementAndGet();
                    }
                    // 4) ordem a mercado: o que nao executou e devolvido
                    if (aMercado) {
                        if (ehCompra && o.reservaRestante().signum() > 0) {
                            BigDecimal[] cx = caixa.get(conta);
                            synchronized (cx) {
                                cx[1] = cx[1].subtract(o.reservaRestante()); cx[0] = cx[0].add(o.reservaRestante());
                            }
                        } else if (!ehCompra && o.quantidadeRestante().signum() > 0) {
                            BigDecimal[] at = ativos.get(conta + ":" + ticker);
                            synchronized (at) {
                                at[1] = at[1].subtract(o.quantidadeRestante()); at[0] = at[0].add(o.quantidadeRestante());
                            }
                        }
                    }
                }
                return null;
            }));
        }
        largada.countDown();
        for (Future<?> f : fs) f.get(60, TimeUnit.SECONDS);
        pool.shutdown();

        assertTrue(negocios.get() > 100, "o teste deveria gerar muitos negocios: " + negocios.get());
        assertEquals(0, caixaInicial.compareTo(soma(caixa.values())), "dinheiro criado ou destruido");
        for (String t : tickers) {
            assertEquals(0, ativosIniciais.get(t).compareTo(somaTicker(ativos, t)), t + " criado ou destruido");
        }
        for (BigDecimal[] v : caixa.values()) assertTrue(v[0].signum() >= 0 && v[1].signum() >= 0);
        for (BigDecimal[] v : ativos.values()) assertTrue(v[0].signum() >= 0 && v[1].signum() >= 0);

        // Livro nunca fica cruzado (melhor compra < melhor venda), exceto com ordens da mesma conta.
        System.out.printf("Estresse: %d negocios, %d ordens restantes nos livros, %d esperas por lock%n",
                negocios.get(), ger.ordensNosLivros(), ger.esperasPorLock());
    }

    private static void liquidar(Execucao e, String ticker, Map<Long, BigDecimal[]> caixa,
                                 Map<String, BigDecimal[]> ativos) {
        long primeiro = Math.min(e.compradorId(), e.vendedorId());
        long segundo = Math.max(e.compradorId(), e.vendedorId());
        synchronized (caixa.get(primeiro)) {
            synchronized (caixa.get(segundo)) {
                BigDecimal[] cc = caixa.get(e.compradorId());
                BigDecimal[] cv = caixa.get(e.vendedorId());
                cc[1] = cc[1].subtract(e.reservaConsumida());
                cc[0] = cc[0].add(e.reservaConsumida().subtract(e.valor()));
                cv[0] = cv[0].add(e.valor());
                BigDecimal[] av = ativos.get(e.vendedorId() + ":" + ticker);
                BigDecimal[] ac = ativos.get(e.compradorId() + ":" + ticker);
                synchronized (av) { av[1] = av[1].subtract(e.quantidade()); }
                synchronized (ac) { ac[0] = ac[0].add(e.quantidade()); }
            }
        }
    }

    private static BigDecimal soma(Collection<BigDecimal[]> vs) {
        return vs.stream().map(v -> v[0].add(v[1])).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal somaTicker(Map<String, BigDecimal[]> ativos, String t) {
        return ativos.entrySet().stream().filter(e -> e.getKey().endsWith(":" + t))
                .map(e -> e.getValue()[0].add(e.getValue()[1])).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
