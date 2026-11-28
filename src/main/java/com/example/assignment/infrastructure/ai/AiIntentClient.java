package com.example.assignment.infrastructure.ai;

import java.util.function.Consumer;

public interface AiIntentClient {
    AiToolCall selectTool(String userMessage);
    String summarizeToolResult(String userMessage, AiToolCall toolCall, String toolResultJson);
    String streamToolResult(String userMessage, AiToolCall toolCall, String toolResultJson, Consumer<String> onToken);
}
