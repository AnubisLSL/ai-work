package com.example.assignment.infrastructure.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

@Component
public class DashScopeIntentClient implements AiIntentClient {
    private static final Logger log = LoggerFactory.getLogger(DashScopeIntentClient.class);
    private static final String SYSTEM_PROMPT = "你是工单系统助手。对于创建工单、查询工单或关闭工单的请求，必须调用对应工具；不要声称完成了未执行的操作。" +
            "创建时提取标题、描述和优先级；关闭时提取工单编号。普通问候或与工单无关的问题可以直接回答，不调用工具。";
    private final ObjectMapper mapper;
    private final RestClient client;
    private final HttpClient httpClient;
    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final Duration readTimeout;
    private final List<Map<String, Object>> tools;

    public DashScopeIntentClient(ObjectMapper mapper,
            @Value("${app.ai.api-key:}") String apiKey,
            @Value("${app.ai.base-url:https://dashscope.aliyuncs.com/compatible-mode/v1}") String baseUrl,
            @Value("${app.ai.model:qwen-max}") String model,
            @Value("${app.ai.connect-timeout:3s}") Duration connectTimeout,
            @Value("${app.ai.read-timeout:30s}") Duration readTimeout) {
        this.mapper = mapper;
        this.apiKey = apiKey;
        this.model = model;
        this.baseUrl = baseUrl;
        this.readTimeout = readTimeout;
        this.httpClient = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(readTimeout);
        this.client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
        this.tools = buildTools();
    }

    @Override
    public AiToolCall selectTool(String userMessage) {
        requireApiKey();
        long startedAt = System.nanoTime();
        Map<String, Object> payload = Map.of("model", model, "temperature", 0,
                "parallel_tool_calls", false, "tool_choice", "auto",
                "messages", List.of(Map.of("role", "system", "content", SYSTEM_PROMPT),
                        Map.of("role", "user", "content", userMessage)), "tools", tools);
        JsonNode response = send(payload, "select_tool", startedAt);
        JsonNode assistantMessage = response.path("choices").path(0).path("message");
        JsonNode calls = assistantMessage.path("tool_calls");
        if (!calls.isArray() || calls.isEmpty()) {
            String content = assistantMessage.path("content").asText("");
            log.info("ai.function_call.no_tool model={} elapsedMs={}", model, elapsedMs(startedAt));
            return new AiToolCall(null, "CHAT", null, assistantMessage.deepCopy(), content);
        }
        if (calls.size() != 1) throw new IllegalStateException("Only one tool call is supported per request");
        JsonNode call = calls.get(0);
        String id = call.path("id").asText("");
        String name = call.path("function").path("name").asText("");
        String argumentsJson = call.path("function").path("arguments").asText("{}");
        try {
            JsonNode arguments = mapper.readTree(argumentsJson);
            log.info("ai.function_call.selected model={} tool={} elapsedMs={}", model, name, elapsedMs(startedAt));
            return new AiToolCall(id, name, arguments, assistantMessage.deepCopy(), null);
        } catch (Exception ex) {
            log.warn("ai.function_call.invalid_arguments tool={} errorType={}", name, ex.getClass().getSimpleName());
            throw new IllegalStateException("AI returned invalid function arguments", ex);
        }
    }

    @Override
    public String summarizeToolResult(String userMessage, AiToolCall toolCall, String toolResultJson) {
        requireApiKey();
        long startedAt = System.nanoTime();
        JsonNode response = send(Map.of("model", model, "temperature", 0,
                "messages", buildToolResultMessages(userMessage, toolCall, toolResultJson)),
                "summarize_tool_result", startedAt);
        String answer = response.path("choices").path(0).path("message").path("content").asText("");
        return answer.isBlank() ? "操作已完成。" : answer;
    }

    @Override
    public String streamToolResult(String userMessage, AiToolCall toolCall, String toolResultJson, Consumer<String> onToken) {
        requireApiKey();
        long startedAt = System.nanoTime();
        Map<String, Object> payload = Map.of("model", model, "temperature", 0, "stream", true,
                "messages", buildToolResultMessages(userMessage, toolCall, toolResultJson));
        String endpoint = baseUrl.endsWith("/") ? baseUrl + "chat/completions" : baseUrl + "/chat/completions";
        for (int attempt = 1; attempt <= 2; attempt++) {
            StringBuilder answer = new StringBuilder();
            try {
                log.info("ai.stream.started model={} operation=tool_result attempt={}", model, attempt);
                HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint)).timeout(readTimeout)
                        .header("Authorization", "Bearer " + apiKey)
                        .header("Content-Type", "application/json")
                        .header("Accept", "text/event-stream")
                        .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload))).build();
                HttpResponse<Stream<String>> response = httpClient.send(request, HttpResponse.BodyHandlers.ofLines());
                try (Stream<String> lines = response.body()) {
                    if (response.statusCode() < 200 || response.statusCode() >= 300) {
                        String errorBody = lines.limit(5).reduce("", (a, b) -> a + b);
                        throw new IOException("DashScope returned HTTP " + response.statusCode() + ": " + errorBody);
                    }
                    var iterator = lines.iterator();
                    while (iterator.hasNext()) {
                        String line = iterator.next();
                        if (!line.startsWith("data:")) continue;
                        String data = line.substring(5).trim();
                        if (data.isEmpty() || "[DONE]".equals(data)) continue;
                        JsonNode event = mapper.readTree(data);
                        String token = event.path("choices").path(0).path("delta").path("content").asText("");
                        if (!token.isEmpty()) {
                            answer.append(token);
                            onToken.accept(token);
                        }
                    }
                }
                log.info("ai.stream.completed model={} attempt={} outputChars={} elapsedMs={}",
                        model, attempt, answer.length(), elapsedMs(startedAt));
                return answer.isEmpty() ? "操作已完成。" : answer.toString();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("AI streaming request interrupted", ex);
            } catch (Exception ex) {
                log.warn("ai.stream.failed model={} attempt={} partialChars={} errorType={}",
                        model, attempt, answer.length(), ex.getClass().getSimpleName());
                if (attempt == 2 || !answer.isEmpty()) {
                    throw new IllegalStateException("AI streaming response failed", ex);
                }
            }
        }
        throw new IllegalStateException("AI streaming response failed");
    }

    private List<Map<String, Object>> buildToolResultMessages(String userMessage, AiToolCall toolCall, String toolResultJson) {
        requireApiKey();
        try {
            JsonNode result = mapper.readTree(toolResultJson);
            return List.of(
                    Map.of("role", "system", "content", SYSTEM_PROMPT + "请根据工具执行结果，用简洁中文回复用户。"),
                    Map.of("role", "user", "content", userMessage),
                    Map.of("role", "assistant", "tool_calls", toolCall.assistantMessage().path("tool_calls")),
                    Map.of("role", "tool", "tool_call_id", toolCall.id(), "content", result.toString()));
        } catch (Exception ex) {
            throw new IllegalStateException("Could not build function result conversation", ex);
        }
    }

    private JsonNode send(Map<String, Object> payload, String operation, long startedAt) {
        RestClientException last = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            log.info("ai.request.started model={} operation={} attempt={}", model, operation, attempt);
            try {
                JsonNode response = client.post().uri("/chat/completions")
                        .contentType(MediaType.APPLICATION_JSON).headers(h -> h.setBearerAuth(apiKey))
                        .body(payload).retrieve().body(JsonNode.class);
                if (response == null) throw new IllegalStateException("AI response is empty");
                log.info("ai.request.completed model={} operation={} attempt={} elapsedMs={}",
                        model, operation, attempt, elapsedMs(startedAt));
                return response;
            } catch (RestClientException ex) {
                last = ex;
                log.warn("ai.request.http_failure model={} operation={} attempt={} errorType={}",
                        model, operation, attempt, ex.getClass().getSimpleName());
                if (attempt == 1) try { Thread.sleep(250); } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("AI request interrupted", interrupted);
                }
            }
        }
        throw new IllegalStateException("AI service request failed after retry", last);
    }

    private void requireApiKey() {
        if (apiKey == null || apiKey.isBlank()) {
            log.error("ai.request.rejected reason=missing_api_key model={}", model);
            throw new IllegalStateException("DashScope API key is not configured");
        }
    }

    private List<Map<String, Object>> buildTools() {
        Map<String, Object> createParams = Map.of("type", "object", "additionalProperties", false,
                "properties", Map.of("title", Map.of("type", "string", "description", "工单标题，最多120字"),
                        "description", Map.of("type", "string", "description", "问题详情，最多2000字"),
                        "priority", Map.of("type", "string", "enum", List.of("LOW", "NORMAL", "HIGH"))),
                "required", List.of("title", "description", "priority"));
        Map<String, Object> closeParams = Map.of("type", "object", "additionalProperties", false,
                "properties", Map.of("ticketId", Map.of("type", "integer", "description", "待关闭的工单编号")),
                "required", List.of("ticketId"));
        Map<String, Object> queryParams = Map.of("type", "object", "properties", Map.of(), "additionalProperties", false);
        return List.of(function("create_ticket", "创建工单", createParams),
                function("query_tickets", "查询工单列表", queryParams),
                function("close_ticket", "关闭指定工单", closeParams));
    }

    private Map<String, Object> function(String name, String description, Map<String, Object> parameters) {
        return Map.of("type", "function", "function", Map.of("name", name, "description", description, "parameters", parameters));
    }

    private long elapsedMs(long startedAt) { return (System.nanoTime() - startedAt) / 1_000_000; }
}
