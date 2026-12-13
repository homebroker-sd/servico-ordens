package br.com.homebroker.ordens.controller;

import br.com.homebroker.ordens.dto.*;
import br.com.homebroker.ordens.service.OrdemService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/ordens")
public class OrdemController {

    private final OrdemService service;

    public OrdemController(OrdemService service) {
        this.service = service;
    }

    /** O cliente gera a Idempotency-Key (um UUID) e a reusa se precisar repetir a requisicao. */
    @PostMapping
    public ResponseEntity<OrdemResponse> criar(@RequestHeader("Idempotency-Key") String chave,
                                               @Valid @RequestBody CriarOrdemRequest request) {
        OrdemResponse r = service.criar(request, chave);
        return ResponseEntity.status(HttpStatus.CREATED).location(URI.create("/api/ordens/" + r.id())).body(r);
    }

    @GetMapping
    public List<OrdemResponse> listar(@RequestParam(required = false) Long contaId) {
        return service.listar(contaId);
    }

    @GetMapping("/{id}")
    public OrdemResponse buscar(@PathVariable UUID id) {
        return service.buscar(id);
    }

    @DeleteMapping("/{id}")
    public OrdemResponse cancelar(@PathVariable UUID id, @RequestParam(required = false) Long contaId) {
        return service.cancelar(id, contaId);
    }

    @GetMapping("/livro/{ticker}")
    public LivroResponse livro(@PathVariable String ticker) {
        return service.livro(ticker);
    }

    @GetMapping("/negocios")
    public List<NegocioResponse> negocios(@RequestParam(required = false) String ticker) {
        return service.negocios(ticker);
    }

    @GetMapping("/ativos")
    public Set<String> ativos() {
        return service.ativos();
    }

    @GetMapping("/metricas")
    public MetricasResponse metricas() {
        return service.metricas();
    }
}
