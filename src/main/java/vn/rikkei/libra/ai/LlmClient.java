package vn.rikkei.libra.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vn.rikkei.libra.common.BusinessException;

@Component
public class LlmClient {

    private static final Logger log = LoggerFactory.getLogger(LlmClient.class);
    private static final long MAX_RETRY_AFTER_SECONDS = 3L;
    private static final long DEFAULT_429_RETRY_MILLIS = 1000L;

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final long timeoutSeconds;

    public LlmClient(
            ObjectMapper objectMapper,
            @Value("${llm.base-url}") String baseUrl,
            @Value("${llm.api-key}") String apiKey,
            @Value("${llm.model}") String model,
            @Value("${llm.timeout-seconds}") long timeoutSeconds) {
        this.objectMapper = objectMapper;
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim();
        this.apiKey = apiKey == null ? "" : apiKey;
        this.model = model;
        this.timeoutSeconds = Math.max(1L, timeoutSeconds);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(this.timeoutSeconds))
                .build();
    }

    public String getModel() {
        return model;
    }

    public String completeChat(String systemPrompt, String userMessage) {
        String payload = serializeRequest(systemPrompt, userMessage);
        HttpRequest request = buildHttpRequest(payload);

        HttpResponse<String> response = sendWith429Retry(request);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            log.warn("LLM HTTP error status={}", response.statusCode());
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNAVAILABLE",
                    "Dịch vụ AI tạm thời không khả dụng");
        }

        return extractAssistantContent(response.body());
    }

    private String serializeRequest(String systemPrompt, String userMessage) {
        Map<String, Object> body = Map.of(
                "model", model,
                "temperature", 0.2,
                "response_format", Map.of("type", "json_object"),
                "messages", List.of(
                        Map.of("role", "system", "content", systemPrompt),
                        Map.of("role", "user", "content", userMessage)));
        try {
            return objectMapper.writeValueAsString(body);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                    "Không thể tạo yêu cầu AI");
        }
    }

    private HttpRequest buildHttpRequest(String payload) {
        String trimmedBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        try {
            URI uri = URI.create(trimmedBase + "/chat/completions");
            return HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                    .build();
        } catch (IllegalArgumentException ex) {
            log.warn("Invalid LLM endpoint URL");
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNAVAILABLE",
                    "Cấu hình dịch vụ AI không hợp lệ");
        }
    }

    private HttpResponse<String> sendWith429Retry(HttpRequest request) {
        HttpResponse<String> response = sendOnce(request);
        if (response.statusCode() == 429) {
            sleepBeforeRetry(computeRetryDelayMillis(response));
            response = sendOnce(request);
        }
        return response;
    }

    private HttpResponse<String> sendOnce(HttpRequest request) {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNAVAILABLE",
                    "Yêu cầu tới dịch vụ AI bị gián đoạn");
        } catch (IOException ex) {
            log.warn("LLM transport failure: {}", ex.getClass().getSimpleName());
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNAVAILABLE",
                    "Không thể kết nối tới dịch vụ AI");
        }
    }

    private long computeRetryDelayMillis(HttpResponse<?> response) {
        Optional<String> retryAfter = response.headers().firstValue("Retry-After");
        if (retryAfter.isPresent()) {
            try {
                long seconds = Long.parseLong(retryAfter.get().trim());
                return Math.min(MAX_RETRY_AFTER_SECONDS, Math.max(0L, seconds)) * 1000L;
            } catch (NumberFormatException ignored) {
                // Dùng thời gian chờ mặc định khi không đọc được Retry-After
            }
        }
        return DEFAULT_429_RETRY_MILLIS;
    }

    private void sleepBeforeRetry(long millis) {
        if (millis <= 0L) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNAVAILABLE",
                    "Yêu cầu tới dịch vụ AI bị gián đoạn");
        }
    }

    private String extractAssistantContent(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            throw new InvalidLlmOutputException("Empty response body");
        }
        try {
            JsonNode root = objectMapper.readTree(responseBody);
            JsonNode choices = root.path("choices");
            if (!choices.isArray() || choices.isEmpty()) {
                throw new InvalidLlmOutputException("Missing choices array");
            }
            JsonNode contentNode = choices.get(0).path("message").path("content");
            if (!contentNode.isTextual()) {
                throw new InvalidLlmOutputException("Missing message.content");
            }
            return contentNode.asText();
        } catch (JsonProcessingException ex) {
            throw new InvalidLlmOutputException("Malformed JSON envelope from LLM");
        }
    }

    static class InvalidLlmOutputException extends RuntimeException {
        InvalidLlmOutputException(String message) {
            super(message);
        }
    }
}

