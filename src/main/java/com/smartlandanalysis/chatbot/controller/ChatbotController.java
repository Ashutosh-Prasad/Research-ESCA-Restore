package com.smartlandanalysis.chatbot.controller;

import com.smartlandanalysis.chatbot.dto.ChatRequest;
import com.smartlandanalysis.chatbot.dto.ChatResponse;
import com.smartlandanalysis.chatbot.service.ChatbotService;
import org.springframework.web.bind.annotation.*;

/**
 * ChatbotController — exposes the AI explanation chatbot endpoint.
 *
 * POST /chat
 *   Accepts a user question and optional land plot context.
 *   Returns an AI-enhanced natural language explanation of analysis results.
 *   Falls back to structured text when AI is not configured.
 *
 * Example requests:
 *
 *   // Ask about results for a specific plot
 *   POST /chat
 *   { "userMessage": "Which plant should I grow?",
 *     "landPlotId": 1 }
 *
 *   // Ask about a specific plant on a plot
 *   POST /chat
 *   { "userMessage": "Why is Mango not suitable in some segments?",
 *     "landPlotId": 1,
 *     "plantName": "Mango" }
 *
 *   // General question (no plot context)
 *   POST /chat
 *   { "userMessage": "What does data confidence mean?" }
 */
@RestController
@RequestMapping("/chat")
public class ChatbotController {

    private final ChatbotService chatbotService;

    public ChatbotController(ChatbotService chatbotService) {
        this.chatbotService = chatbotService;
    }

    @PostMapping
    public ChatResponse chat(@RequestBody ChatRequest request) {
        return chatbotService.chat(request);
    }
}
