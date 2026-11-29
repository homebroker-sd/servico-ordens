package br.com.homebroker.ordens.repository;

import br.com.homebroker.ordens.model.Ordem;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import java.util.UUID;

public interface OrdemRepository extends JpaRepository<Ordem, Long> {
    Optional<Ordem> findByChaveIdempotencia(String chaveIdempotencia);
    Optional<Ordem> findByUuid(UUID uuid);
}
