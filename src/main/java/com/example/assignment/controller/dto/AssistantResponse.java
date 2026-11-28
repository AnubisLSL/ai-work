package com.example.assignment.controller.dto;

import java.util.List;

public record AssistantResponse(String recognizedAction, String message, TicketResponse ticket,
                                List<TicketResponse> tickets) { }
