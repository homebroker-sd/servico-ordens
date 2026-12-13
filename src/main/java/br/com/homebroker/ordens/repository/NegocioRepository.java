package br.com.homebroker.ordens.repository;

import br.com.homebroker.ordens.model.Negocio;
import br.com.homebroker.ordens.model.StatusNegocio;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface NegocioRepository extends JpaRepository<Negocio, UUID> {
    List<Negocio> findTop50ByTickerOrderByCriadoEmDesc(String ticker);
    List<Negocio> findTop50ByOrderByCriadoEmDesc();
    List<Negocio> findByStatusOrderByCriadoEmAsc(StatusNegocio status);
    long countByStatus(StatusNegocio status);
}
