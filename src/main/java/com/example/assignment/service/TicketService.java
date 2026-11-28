package com.example.assignment.service;

import com.example.assignment.controller.dto.*;
import com.example.assignment.entity.Ticket;
import com.example.assignment.infrastructure.ai.AiIntentClient;
import com.example.assignment.infrastructure.ai.AiToolCall;
import com.example.assignment.mapper.TicketMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

@Service
public class TicketService {
    private static final Logger log = LoggerFactory.getLogger(TicketService.class);
    private final TicketMapper ticketMapper;
    private final AiIntentClient aiIntentClient;
    private final ObjectMapper objectMapper;

    public TicketService(TicketMapper ticketMapper, AiIntentClient aiIntentClient, ObjectMapper objectMapper) {
        this.ticketMapper = ticketMapper; this.aiIntentClient = aiIntentClient; this.objectMapper = objectMapper;
    }

    @Transactional
    public TicketResponse create(CreateTicketRequest request) {
        Ticket ticket = new Ticket(request.title().trim(), request.description().trim(), normalizePriority(request.priority()));
        ticketMapper.insert(ticket);
        log.info("ticket.created ticketId={} priority={} source=api", ticket.getId(), ticket.getPriority());
        return TicketResponse.from(ticket);
    }

    @Transactional(readOnly = true)
    public List<TicketResponse> list() {
        List<Ticket> tickets = ticketMapper.selectAll();
        log.info("ticket.listed count={}", tickets.size());
        return tickets.stream().map(TicketResponse::from).toList();
    }

    @Transactional
    public TicketResponse close(long id) {
        Ticket ticket = ticketMapper.selectById(id);
        if (ticket == null) throw new TicketNotFoundException(id);
        ticket.close(); ticketMapper.update(ticket);
        log.info("ticket.closed ticketId={} source=api", id);
        return TicketResponse.from(ticket);
    }

    @Transactional
    public AssistantResponse handle(String message) {
        AiToolCall call = aiIntentClient.selectTool(message);
        if ("CHAT".equals(call.name())) return new AssistantResponse("CHAT", call.assistantContent(), null, List.of());
        ToolExecution execution = executeTool(call);
        String answer = aiIntentClient.summarizeToolResult(message, call, execution.resultJson());
        return execution.toResponse(answer);
    }

    @Transactional
    public AssistantResponse handleStream(String message, Consumer<String> onToken) {
        log.info("assistant.sse.started inputChars={}", message.length());
        AiToolCall call = aiIntentClient.selectTool(message);
        if ("CHAT".equals(call.name())) {
            streamText(call.assistantContent(), onToken);
            return new AssistantResponse("CHAT", call.assistantContent(), null, List.of());
        }
        ToolExecution execution = executeTool(call);
        String answer = aiIntentClient.streamToolResult(message, call, execution.resultJson(), onToken);
        log.info("assistant.sse.completed action={}", execution.action());
        return execution.toResponse(answer);
    }

    private ToolExecution executeTool(AiToolCall call) {
        return switch (call.name()) {
            case "create_ticket" -> {
                String title = requiredText(call, "title", 120);
                String description = requiredText(call, "description", 2000);
                String priority = normalizePriority(call.arguments().path("priority").asText("NORMAL"));
                Ticket ticket = new Ticket(title, description, priority);
                ticketMapper.insert(ticket);
                TicketResponse response = TicketResponse.from(ticket);
                log.info("assistant.tool.executed tool=create_ticket ticketId={} priority={}", ticket.getId(), priority);
                yield new ToolExecution("CREATE_TICKET", response, List.of(), toJson(Map.of("success", true, "ticket", response)));
            }
            case "query_tickets" -> {
                List<TicketResponse> tickets = ticketMapper.selectAll().stream().map(TicketResponse::from).toList();
                log.info("assistant.tool.executed tool=query_tickets resultCount={}", tickets.size());
                yield new ToolExecution("QUERY_TICKETS", null, tickets,
                        toJson(Map.of("success", true, "count", tickets.size(), "tickets", tickets)));
            }
            case "close_ticket" -> {
                long id = requiredTicketId(call);
                Ticket ticket = ticketMapper.selectById(id);
                if (ticket == null) throw new TicketNotFoundException(id);
                ticket.close(); ticketMapper.update(ticket);
                TicketResponse response = TicketResponse.from(ticket);
                log.info("assistant.tool.executed tool=close_ticket ticketId={}", id);
                yield new ToolExecution("CLOSE_TICKET", response, List.of(), toJson(Map.of("success", true, "ticket", response)));
            }
            default -> {
                log.warn("assistant.tool.rejected tool={}", call.name());
                throw new InvalidAiIntentException();
            }
        };
    }

    private void streamText(String text, Consumer<String> onToken) {
        if (text == null || text.isBlank()) return;
        int offset = 0;
        while (offset < text.length()) {
            int end = Math.min(offset + 12, text.length());
            if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) end--;
            onToken.accept(text.substring(offset, end));
            offset = end;
        }
    }

    private String requiredText(AiToolCall call, String key, int maxLength) {
        String value = call.arguments().path(key).asText("").trim();
        if (value.isBlank() || value.length() > maxLength) throw new IllegalArgumentException("Invalid " + key + " in AI tool arguments");
        return value;
    }

    private long requiredTicketId(AiToolCall call) {
        if (!call.arguments().path("ticketId").canConvertToLong() || call.arguments().path("ticketId").asLong() <= 0)
            throw new IllegalArgumentException("AI tool arguments require a positive ticketId");
        return call.arguments().path("ticketId").asLong();
    }

    private String toJson(Object value) {
        try { return objectMapper.writeValueAsString(value); }
        catch (JsonProcessingException ex) { throw new IllegalStateException("Could not serialize tool result", ex); }
    }

    private String normalizePriority(String priority) {
        if (priority == null || priority.isBlank()) return "NORMAL";
        String value = priority.toUpperCase(Locale.ROOT);
        return List.of("LOW", "NORMAL", "HIGH").contains(value) ? value : "NORMAL";
    }

    private record ToolExecution(String action, TicketResponse ticket, List<TicketResponse> tickets, String resultJson) {
        private AssistantResponse toResponse(String answer) { return new AssistantResponse(action, answer, ticket, tickets); }
    }
}
