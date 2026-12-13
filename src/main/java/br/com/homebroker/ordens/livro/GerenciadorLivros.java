package br.com.homebroker.ordens.livro;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

/**
 * Um livro + um lock justo por ativo.
 *
 *  - computeIfAbsent do ConcurrentHashMap garante que duas threads nunca criam dois livros para
 *    o mesmo ativo.
 *  - Ordens de BTC ficam serializadas entre si (exclusao mutua), mas uma ordem de BTC nunca espera
 *    uma de ETH: o paralelismo e por ativo (granularidade fina de lock).
 *  - O lock e justo (fair): ordens sao processadas na ordem em que chegaram ao lock.
 */
public class GerenciadorLivros {

    private record Entrada(LivroOfertas livro, ReentrantLock lock) { }

    private final Map<String, Entrada> livros = new ConcurrentHashMap<>();
    private final AtomicLong sequencia = new AtomicLong();
    private final AtomicLong esperasPorLock = new AtomicLong();
    private final long timeoutMs;

    public GerenciadorLivros(long timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    /** Executa a operacao com acesso exclusivo ao livro do ativo. */
    public <T> T comLivro(String ticker, Function<LivroOfertas, T> operacao) {
        Entrada e = livros.computeIfAbsent(ticker, t -> new Entrada(new LivroOfertas(), new ReentrantLock(true)));
        if (e.lock().isLocked()) esperasPorLock.incrementAndGet();
        try {
            if (!e.lock().tryLock(timeoutMs, TimeUnit.MILLISECONDS)) {
                throw new LivroOcupadoException("Livro de " + ticker + " ocupado, tente novamente");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new LivroOcupadoException("Interrompido aguardando o livro de " + ticker);
        }
        try {
            return operacao.apply(e.livro());
        } finally {
            e.lock().unlock();
        }
    }

    /** Troca o livro de um ativo por um novo (usado para reconstruir a partir do banco). */
    public void substituir(String ticker, LivroOfertas novo) {
        Entrada e = livros.computeIfAbsent(ticker, t -> new Entrada(new LivroOfertas(), new ReentrantLock(true)));
        e.lock().lock();
        try {
            livros.put(ticker, new Entrada(novo, e.lock()));
        } finally {
            e.lock().unlock();
        }
    }

    /** Numero global e crescente: define a prioridade de tempo entre ordens de mesmo preco. */
    public long proximaSequencia() {
        return sequencia.incrementAndGet();
    }

    public void ajustarSequencia(long minimo) {
        sequencia.accumulateAndGet(minimo, Math::max);
    }

    public long esperasPorLock() {
        return esperasPorLock.get();
    }

    public int ordensNosLivros() {
        return livros.values().stream().mapToInt(e -> e.livro().tamanho()).sum();
    }

    public static class LivroOcupadoException extends RuntimeException {
        public LivroOcupadoException(String msg) {
            super(msg);
        }
    }
}
