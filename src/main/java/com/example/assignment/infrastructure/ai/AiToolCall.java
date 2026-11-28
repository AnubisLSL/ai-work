package com.example.assignment.infrastructure.ai;

import com.fasterxml.jackson.databind.JsonNode;

public record AiToolCall(String id, String name, JsonNode arguments, JsonNode assistantMessage, String assistantContent) { }
