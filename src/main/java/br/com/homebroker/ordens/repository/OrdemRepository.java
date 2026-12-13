package br.com.homebroker.ordens.repository;

import br.com.homebroker.ordens.model.Ordem;
import br.com.homebroker.ordens.model.StatusOrdem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrdemRepository extends JpaRepository<Ordem, UUID> {
    Optional<Ordem> findByChaveIdempotencia(String chave);
    List<Ordem> findTop100ByContaIdOrderByCriadaEmDesc(Long contaId);
    List<Ordem> findTop100ByOrderByCriadaEmDesc();
    List<Ordem> findByStatusInOrderBySequenciaAsc(Collection<StatusOrdem> status);
    List<Ordem> findByTickerAndStatusInOrderBySequenciaAsc(String ticker, Collection<StatusOrdem> status);
    List<Ordem> findByStatus(StatusOrdem status);
    long countByStatus(StatusOrdem status);
}
