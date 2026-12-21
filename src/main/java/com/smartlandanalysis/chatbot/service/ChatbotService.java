package com.smartlandanalysis.chatbot.service;

import com.smartlandanalysis.chatbot.dto.ChatRequest;
import com.smartlandanalysis.chatbot.dto.ChatResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;

/**
 * ChatbotService — optional conversational narration layer.
 *
 * Architecture (strict narration separation):
 * ─────────────────────────────────────────────────────────────────────────
 * This service does NOT perform land analysis. All suitability scores,
 * applicability regimes, feasibility decisions, and structured
 * explanations are computed by the core Java + ESCA-Restore ML pipeline
 * BEFORE this service is called.
 *
 * This service only:
 *   1. Loads the pre-computed analysis context (from ExplanationContextBuilder)
 *   2. Injects it into a prompt that strictly bounds the AI to narrate
 *      the existing results — not derive new analysis
 *   3. Returns the AI's conversational rephrase of the structured output
 *
 * If the AI API is unavailable or the API key is not configured,
 * the system falls back to returning the structured engine output
 * directly — maintaining full functionality without AI dependency.
 *
 * AI Provider: OpenAI GPT-4o-mini (cost-efficient, sufficient for narration)
 * Alternative: Replace the API call with any other provider (Anthropic, Gemini)
 *              by changing the URL and payload format in callOpenAI().
 * ─────────────────────────────────────────────────────────────────────────
 */
@Service
public class ChatbotService {

    private static final Logger log = LoggerFactory.getLogger(ChatbotService.class);

    // ── System prompt — strictly bounds AI to narration role ─────────────────
    private static final String SYSTEM_PROMPT = """
            You are an assistant for a Smart Land Analysis and Plantation Optimization System.
            You help farmers, NGO workers, and students understand land suitability analysis results.
            
            IMPORTANT CONSTRAINTS:
            - You are given pre-computed analysis results as context. Your job is to explain these
              results in simple, friendly language — NOT to perform your own analysis.
            - Do NOT contradict the scores, rankings, or feasibility decisions in the context.
            - Do NOT suggest plants that are not already in the analysis context.
            - Keep responses concise (3-5 sentences maximum for simple questions).
            - Use plain language. Avoid technical jargon unless the user asks for details.
            - If asked something outside the analysis context, say: "This system analyses land
              suitability — for that question, please consult an agricultural expert."
            """;

    @Value("${chatbot.openai.api-key:NOT_CONFIGURED}")
    private String openAiApiKey;

    @Value("${chatbot.openai.model:gpt-4o-mini}")
    private String openAiModel;

    @Value("${chatbot.enabled:false}")
    private boolean chatbotEnabled;

    private final ExplanationContextBuilder contextBuilder;
    private final RestTemplate restTemplate = new RestTemplate();

    public ChatbotService(ExplanationContextBuilder contextBuilder) {
        this.contextBuilder = contextBuilder;
    }

    // ── Main API ──────────────────────────────────────────────────────────────

    public ChatResponse chat(ChatRequest request) {

        if (request.getUserMessage() == null || request.getUserMessage().isBlank()) {
            return new ChatResponse(
                    "Please enter a question about your land analysis results.",
                    "No message provided.", false);
        }

        // Build context from stored analysis results
        String context = (request.getLandPlotId() != null)
                ? contextBuilder.buildContext(request.getLandPlotId(), request.getPlantName())
                : contextBuilder.buildGenericContext();

        String contextSummary = buildContextSummary(request.getLandPlotId(), request.getPlantName());

        // Try AI-enhanced response first
        if (chatbotEnabled && !"NOT_CONFIGURED".equals(openAiApiKey)) {
            try {
                String aiReply = callOpenAI(request.getUserMessage(), context);
                return new ChatResponse(aiReply, contextSummary, true);
            } catch (Exception e) {
                log.warn("OpenAI call failed — returning structured fallback. Reason: {}", e.getMessage());
            }
        }

        // Fallback: return the structured context as the reply
        String fallbackReply = buildFallbackReply(request.getUserMessage(), context);
        return new ChatResponse(fallbackReply, contextSummary, false);
    }

    // ── OpenAI API call ───────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private String callOpenAI(String userMessage, String context) {

        String url = "https://api.openai.com/v1/chat/completions";

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(openAiApiKey);

        // Inject context into the user message so AI cannot ignore it
        String enrichedUserMessage = "ANALYSIS CONTEXT:\n" + context
                + "\n\nUSER QUESTION: " + userMessage;

        Map<String, Object> body = Map.of(
                "model",       openAiModel,
                "max_tokens",  300,    // keep responses concise
                "temperature", 0.4,    // lower = more factual, less creative
                "messages", List.of(
                        Map.of("role", "system",  "content", SYSTEM_PROMPT),
                        Map.of("role", "user",    "content", enrichedUserMessage)
                )
        );

        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(body, headers);
        Map<String, Object> response = restTemplate.postForObject(url, entity, Map.class);

        if (response == null) throw new RuntimeException("Null response from OpenAI");

        List<Map<String, Object>> choices = (List<Map<String, Object>>) response.get("choices");
        if (choices == null || choices.isEmpty()) throw new RuntimeException("No choices in OpenAI response");

        Map<String, Object> message = (Map<String, Object>) choices.get(0).get("message");
        return (String) message.get("content");
    }

    // ── Fallback reply ────────────────────────────────────────────────────────

    /**
     * When AI is not configured or fails, returns the raw structured context
     * with a friendly header — the system remains fully functional without AI.
     */
    private String buildFallbackReply(String userQuestion, String context) {
        return "Here is what the analysis found for your question: \""
                + userQuestion + "\"\n\n" + context
                + "\n\nFor a more conversational explanation, configure the OpenAI API key "
                + "in application.properties (chatbot.openai.api-key).";
    }

    private String buildContextSummary(Long landPlotId, String plantName) {
        if (landPlotId == null) return "General knowledge (no plot context)";
        if (plantName != null && !plantName.isBlank())
            return "Land plot " + landPlotId + ", plant: " + plantName;
        return "Land plot " + landPlotId + " (all plants)";
    }
}
