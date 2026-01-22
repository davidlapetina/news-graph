package com.example.service;

import com.example.model.EntityNode;
import com.example.model.ExtractedGraph;
import com.example.model.NewsItem;
import com.example.model.RelationEdge;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@ApplicationScoped
public class LlmExtractor {

    private static final Logger LOG = Logger.getLogger(LlmExtractor.class);

    private static final Set<String> VALID_ENTITY_TYPES = Set.of(
        "Company", "Government", "CentralBank", "Indicator", "Region", "Sector", "Person"
    );

    private static final Set<String> VALID_RELATION_TYPES = Set.of(
        "MENTIONS", "AFFECTS", "INFLUENCES", "OPERATES_IN", "BELONGS_TO"
    );

    @ConfigProperty(name = "llm.api.url", defaultValue = "http://localhost:11434/api/generate")
    String llmApiUrl;

    @ConfigProperty(name = "llm.model", defaultValue = "llama3.2")
    String llmModel;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(30))
        .build();

    public ExtractedGraph extract(NewsItem item) {
        try {
            String prompt = buildPrompt(item);
            String response = callLlm(prompt);
            return parseResponse(response);
        } catch (Exception e) {
            LOG.error("Failed to extract graph from news item: " + item.id(), e);
            return new ExtractedGraph(List.of(), List.of());
        }
    }

    private String buildPrompt(NewsItem item) {
        return """
            Extract entities and relationships from the following news article.

            Title: %s
            Content: %s

            Return ONLY a valid JSON object with this exact structure:
            {
              "entities": [
                {"name": "entity name", "type": "entity type"}
              ],
              "relations": [
                {"source": "source entity name", "target": "target entity name", "type": "relation type"}
              ]
            }

            Valid entity types: Company, Government, CentralBank, Indicator, Region, Sector
            Valid relation types: MENTIONS, AFFECTS, INFLUENCES, OPERATES_IN, BELONGS_TO

            Only include entities and relations that are clearly mentioned or implied in the text.
            Do not include any explanation, only the JSON object.
            """.formatted(item.title(), item.content());
    }

    private String callLlm(String prompt) throws Exception {
        String requestBody = objectMapper.writeValueAsString(new LlmRequest(llmModel, prompt, false));

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create(llmApiUrl))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofMinutes(2))
            .POST(HttpRequest.BodyPublishers.ofString(requestBody))
            .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() != 200) {
            throw new RuntimeException("LLM API returned status: " + response.statusCode());
        }

        JsonNode responseJson = objectMapper.readTree(response.body());
        return responseJson.get("response").asText();
    }

    private ExtractedGraph parseResponse(String response) {
        try {
            // Extract JSON from response (LLM might include extra text)
            String json = extractJson(response);
            JsonNode root = objectMapper.readTree(json);

            List<EntityNode> entities = new ArrayList<>();
            List<RelationEdge> relations = new ArrayList<>();

            // Parse entities
            if (root.has("entities") && root.get("entities").isArray()) {
                for (JsonNode entityNode : root.get("entities")) {
                    String name = entityNode.get("name").asText();
                    String type = entityNode.get("type").asText();

                    if (VALID_ENTITY_TYPES.contains(type)) {
                        entities.add(new EntityNode(name, type));
                    } else {
                        LOG.warn("Skipping invalid entity type: " + type);
                    }
                }
            }

            // Parse relations
            if (root.has("relations") && root.get("relations").isArray()) {
                for (JsonNode relationNode : root.get("relations")) {
                    String source = relationNode.get("source").asText();
                    String target = relationNode.get("target").asText();
                    String type = relationNode.get("type").asText();

                    if (VALID_RELATION_TYPES.contains(type)) {
                        relations.add(new RelationEdge(source, target, type));
                    } else {
                        LOG.warn("Skipping invalid relation type: " + type);
                    }
                }
            }

            return new ExtractedGraph(entities, relations);
        } catch (Exception e) {
            LOG.error("Failed to parse LLM response: " + response, e);
            return new ExtractedGraph(List.of(), List.of());
        }
    }

    private String extractJson(String response) {
        // Find JSON object in response
        int start = response.indexOf('{');
        int end = response.lastIndexOf('}');
        if (start != -1 && end != -1 && end > start) {
            return response.substring(start, end + 1);
        }
        return response;
    }

    private record LlmRequest(String model, String prompt, boolean stream) {}
}
