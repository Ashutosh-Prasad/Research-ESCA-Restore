package com.smartlandanalysis.chatbot.dto;

/**
 * Response body from the AI chatbot endpoint.
 */
public class ChatResponse {

    private final String reply;
    private final String contextSummary;   // brief description of what context was injected
    private final boolean aiEnhanced;      // true = AI called; false = fallback explanation used

    public ChatResponse(String reply, String contextSummary, boolean aiEnhanced) {
        this.reply          = reply;
        this.contextSummary = contextSummary;
        this.aiEnhanced     = aiEnhanced;
    }

    public String  getReply()          { return reply; }
    public String  getContextSummary() { return contextSummary; }
    public boolean isAiEnhanced()      { return aiEnhanced; }
}
