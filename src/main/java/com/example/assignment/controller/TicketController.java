package com.example.assignment.controller;

import com.example.assignment.controller.dto.*;
import com.example.assignment.service.TicketService;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.core.task.TaskExecutor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class TicketController {
    private final TicketService ticketService;
    private final TaskExecutor sseTaskExecutor;
    public TicketController(TicketService ticketService, @Qualifier("sseTaskExecutor") TaskExecutor sseTaskExecutor) {
        this.ticketService = ticketService; this.sseTaskExecutor = sseTaskExecutor;
    }

    @PostMapping("/assistant/commands")
    public AssistantResponse command(@Valid @RequestBody AssistantRequest request) {
        return ticketService.handle(request.message());
    }

    @PostMapping(value = "/assistant/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@Valid @RequestBody AssistantRequest request) {
        SseEmitter emitter = new SseEmitter(120_000L);
        String traceId = MDC.get("traceId");
        sseTaskExecutor.execute(() -> {
            if (traceId != null) MDC.put("traceId", traceId);
            try {
                emitter.send(SseEmitter.event().name("start").data(Map.of("traceId", traceId == null ? "" : traceId)));
                AssistantResponse result = ticketService.handleStream(request.message(),
                        token -> sendToken(emitter, token));
                emitter.send(SseEmitter.event().name("result").data(result));
                emitter.send(SseEmitter.event().name("done").data("complete"));
                emitter.complete();
            } catch (Exception ex) {
                org.slf4j.LoggerFactory.getLogger(TicketController.class)
                        .error("assistant.sse.failed errorType={}", ex.getClass().getSimpleName());
                try {
                    emitter.send(SseEmitter.event().name("error").data(Map.of("message", "AI处理失败，请稍后重试")));
                    emitter.complete();
                } catch (Exception ignored) { emitter.completeWithError(ex); }
            } finally { MDC.remove("traceId"); }
        });
        return emitter;
    }

    private void sendToken(SseEmitter emitter, String token) {
        try { emitter.send(SseEmitter.event().name("token").data(token, MediaType.TEXT_PLAIN)); }
        catch (Exception ex) { throw new IllegalStateException("SSE client disconnected", ex); }
    }

    @PostMapping("/tickets")
    public TicketResponse create(@Valid @RequestBody CreateTicketRequest request) { return ticketService.create(request); }

    @GetMapping("/tickets")
    public List<TicketResponse> list() { return ticketService.list(); }

    @PostMapping("/tickets/{id}/close")
    public TicketResponse close(@PathVariable long id) { return ticketService.close(id); }
}
