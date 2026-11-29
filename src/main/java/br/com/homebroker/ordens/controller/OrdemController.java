package br.com.homebroker.ordens.controller;

import br.com.homebroker.ordens.dto.*;
import br.com.homebroker.ordens.service.OrdemService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/ordens")
public class OrdemController {
    private final OrdemService service;
    public OrdemController(OrdemService service) { this.service = service; }

    @PostMapping
    public ResponseEntity<OrdemResponse> criar(@RequestHeader("Idempotency-Key") String chave,
                                                @Valid @RequestBody CriarOrdemRequest request) {
        OrdemResponse resposta = service.criar(request, chave);
        HttpStatus status = resposta.status().name().equals("EXECUTADA") ? HttpStatus.CREATED : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).location(URI.create("/api/ordens/" + resposta.ordemId())).body(resposta);
    }
    @GetMapping("/{uuid}")
    public OrdemResponse buscar(@PathVariable UUID uuid) { return service.buscar(uuid); }
    @GetMapping
    public List<OrdemResponse> listar() { return service.listar(); }
}
