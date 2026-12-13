package br.com.homebroker.ordens.livro;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

/**
 * Um livro + um lock justo (fair) por ativo.
 *
 *  - Ordens de BTC ficam serializadas entre si (exclusao mutua), mas uma ordem de BTC nunca espera
 *    uma de ETH: o paralelismo e por ativo.
 *  - computeIfAbsent do ConcurrentHashMap garante que nunca existem dois livros para o mesmo ativo.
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

    /** Numero crescente: define a prioridade de tempo entre ordens de mesmo preco. */
    public long proximaSequencia() {
        return sequencia.incrementAndGet();
    }

    public void ajustarSequencia(long minimo) {
        sequencia.accumulateAndGet(minimo, Math::max);
    }

    public long esperasPorLock() {
        return esperasPorLock.get();
    }

    public static class LivroOcupadoException extends RuntimeException {
        public LivroOcupadoException(String msg) {
            super(msg);
        }
    }
}
