package com.example.assignment.controller;

import com.example.assignment.service.InvalidAiIntentException;
import com.example.assignment.service.TicketNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;
import java.util.Map;

@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(TicketNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Map<String, Object> notFound(RuntimeException ex) {
        log.warn("api.not_found message={}", ex.getMessage());
        return body(404, ex.getMessage());
    }

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentNotValidException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, Object> badRequest(Exception ex) {
        log.warn("api.bad_request errorType={}", ex.getClass().getSimpleName());
        return body(400, "请求参数无效");
    }

    @ExceptionHandler(InvalidAiIntentException.class)
    @ResponseStatus(HttpStatus.UNPROCESSABLE_ENTITY)
    public Map<String, Object> invalidIntent(RuntimeException ex) {
        log.warn("ai.intent.rejected reason=unsupported_action");
        return body(422, ex.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    @ResponseStatus(HttpStatus.BAD_GATEWAY)
    public Map<String, Object> aiFailure(RuntimeException ex) {
        log.error("integration.failure component=ai errorType={}", ex.getClass().getSimpleName());
        return body(502, "AI服务暂不可用或返回内容无法解析");
    }

    private Map<String, Object> body(int status, String message) {
        return Map.of("timestamp", Instant.now(), "status", status, "message", message);
    }
}
