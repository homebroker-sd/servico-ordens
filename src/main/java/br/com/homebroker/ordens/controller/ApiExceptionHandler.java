package br.com.homebroker.ordens.controller;

import br.com.homebroker.ordens.livro.GerenciadorLivros.LivroOcupadoException;
import br.com.homebroker.ordens.service.Excecoes.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.http.converter.HttpMessageNotReadableException;

import java.time.Instant;
import java.util.Map;

@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(OrdemNaoEncontradaException.class)
    public ResponseEntity<Map<String, Object>> naoEncontrada(RuntimeException ex) {
        return erro(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(OrdemInvalidaException.class)
    public ResponseEntity<Map<String, Object>> invalida(RuntimeException ex) {
        return erro(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(ConflitoException.class)
    public ResponseEntity<Map<String, Object>> conflito(RuntimeException ex) {
        return erro(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(LivroOcupadoException.class)
    public ResponseEntity<Map<String, Object>> ocupado(RuntimeException ex) {
        return erro(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage());
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<Map<String, Object>> semChave(Exception ex) {
        return erro(HttpStatus.BAD_REQUEST, "Informe o cabecalho Idempotency-Key.");
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    public ResponseEntity<Map<String, Object>> corpoInvalido(Exception ex) {
        return erro(HttpStatus.BAD_REQUEST, "Dados da ordem invalidos");
    }

    private ResponseEntity<Map<String, Object>> erro(HttpStatus status, String msg) {
        return ResponseEntity.status(status).body(Map.of("dataHora", Instant.now().toString(),
                "erro", msg == null ? "erro" : msg));
    }
}
