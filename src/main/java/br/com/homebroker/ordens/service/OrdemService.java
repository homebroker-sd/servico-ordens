package br.com.homebroker.ordens.service;

import br.com.homebroker.ordens.client.*;
import br.com.homebroker.ordens.dto.*;
import br.com.homebroker.ordens.model.*;
import br.com.homebroker.ordens.repository.OrdemRepository;
import feign.FeignException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class OrdemService {
    private final OrdemRepository repository;
    private final CotacoesClient cotacoesClient;
    private final CarteiraClient carteiraClient;

    public OrdemService(OrdemRepository repository, CotacoesClient cotacoesClient, CarteiraClient carteiraClient) {
        this.repository = repository;
        this.cotacoesClient = cotacoesClient;
        this.carteiraClient = carteiraClient;
    }

    public OrdemResponse criar(CriarOrdemRequest request, String chave) {
        // Repeticoes com a mesma chave retornam a ordem ja existente.
        var existente = repository.findByChaveIdempotencia(chave);
        if (existente.isPresent()) return OrdemResponse.from(existente.get());

        Ordem ordem = new Ordem(chave, request.contaId(), request.ticker().trim().toUpperCase(Locale.ROOT),
                request.quantidade(), request.tipo());
        try {
            ordem = repository.saveAndFlush(ordem); // Registra a ordem antes das chamadas remotas.
        } catch (DataIntegrityViolationException concorrencia) {
            return repository.findByChaveIdempotencia(chave).map(OrdemResponse::from).orElseThrow(() -> concorrencia);
        }

        try {
            CotacaoResponse cotacao = cotacoesClient.consultarCotacao(ordem.getTicker());
            if (cotacao == null || cotacao.price() == null || cotacao.price().compareTo(BigDecimal.ZERO) <= 0)
                throw new IllegalArgumentException("Cotacao ausente ou invalida.");
            ordem.registrarPreco(cotacao.price());
            repository.saveAndFlush(ordem);

            var pedidoCarteira = new MovimentacaoCarteiraRequest(ordem.getUuid(), ordem.getContaId(), ordem.getTicker(),
                    ordem.getQuantidade(), ordem.getTipo(), ordem.getPrecoUnitario(), ordem.getValorTotal());
            MovimentacaoCarteiraResponse resultado = carteiraClient.movimentar(pedidoCarteira);
            if (resultado != null && resultado.sucesso()) ordem.marcarExecutada();
            else ordem.marcarFalha(resultado == null ? "Resposta vazia da carteira." : resultado.mensagem());
        } catch (FeignException falhaRemota) {
            // Timeout nao prova que a carteira deixou de executar; evitar retry/debito duplicado.
            ordem.atualizarMensagem("Resultado remoto incerto. Consultar/conciliar antes de repetir.");
        } catch (IllegalArgumentException falhaValidacao) {
            ordem.marcarFalha(falhaValidacao.getMessage());
        }
        return OrdemResponse.from(repository.save(ordem));
    }

    @Transactional(readOnly = true)
    public OrdemResponse buscar(UUID uuid) {
        return repository.findByUuid(uuid).map(OrdemResponse::from)
                .orElseThrow(() -> new OrdemNaoEncontradaException("Ordem nao encontrada: " + uuid));
    }

    @Transactional(readOnly = true)
    public List<OrdemResponse> listar() { return repository.findAll().stream().map(OrdemResponse::from).toList(); }
}
