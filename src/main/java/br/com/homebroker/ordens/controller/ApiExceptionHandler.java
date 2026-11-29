package br.com.homebroker.ordens.controller;

import br.com.homebroker.ordens.service.OrdemNaoEncontradaException;
import org.springframework.http.*;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDateTime;
import java.util.Map;

@RestControllerAdvice
public class ApiExceptionHandler {
    @ExceptionHandler(OrdemNaoEncontradaException.class)
    public ResponseEntity<Map<String, Object>> naoEncontrada(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("dataHora", LocalDateTime.now(), "erro", ex.getMessage()));
    }
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<Map<String, Object>> cabecalhoAusente(Exception ex) {
        return ResponseEntity.badRequest().body(Map.of("dataHora", LocalDateTime.now(), "erro", "Informe Idempotency-Key."));
    }
}
