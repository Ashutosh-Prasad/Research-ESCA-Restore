package com.smartlandanalysis.chatbot.dto;

/**
 * Request body for the AI chatbot endpoint.
 *
 * The client sends:
 *   - userMessage   : the user's natural language question
 *   - landPlotId    : optional — used to load analysis context automatically
 *   - plantName     : optional — narrows context to a specific plant
 */
public class ChatRequest {

    private String userMessage;
    private Long   landPlotId;   // optional – loads suitability context
    private String plantName;    // optional – narrows to specific plant

    public String getUserMessage() { return userMessage; }
    public void   setUserMessage(String v) { this.userMessage = v; }
    public Long   getLandPlotId()  { return landPlotId; }
    public void   setLandPlotId(Long v) { this.landPlotId = v; }
    public String getPlantName()   { return plantName; }
    public void   setPlantName(String v) { this.plantName = v; }
}
