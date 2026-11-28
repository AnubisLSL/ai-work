package com.example.assignment.controller.dto;

import com.example.assignment.entity.Ticket;
import java.time.LocalDateTime;

public record TicketResponse(Long id, String title, String description, String priority,
                             String status, LocalDateTime createdAt, LocalDateTime closedAt) {
    public static TicketResponse from(Ticket t) {
        return new TicketResponse(t.getId(), t.getTitle(), t.getDescription(), t.getPriority(),
                t.getStatus(), t.getCreatedAt(), t.getClosedAt());
    }
}
