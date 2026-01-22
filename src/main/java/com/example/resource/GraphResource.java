package com.example.resource;

import com.example.service.GraphService;
import com.example.service.IngestionService;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.util.List;
import java.util.Map;

@Path("/api/graph")
@Produces(MediaType.APPLICATION_JSON)
public class GraphResource {

    @Inject
    GraphService graphService;

    @Inject
    IngestionService ingestionService;

    @GET
    @Path("/latest")
    public List<Map<String, Object>> latest() {
        List<Object> results = graphService.query("""
            MATCH (n:NewsEvent)-[r]->(e)
            RETURN n.title AS news, n.id AS newsId, e.name AS entity, labels(e) AS types, type(r) AS relation
            ORDER BY n.publishedAt DESC
            LIMIT 100
            """);

        return results.stream()
            .filter(r -> r instanceof Map)
            .map(r -> {
                @SuppressWarnings("unchecked")
                Map<String, Object> row = (Map<String, Object>) r;
                return Map.<String, Object>of(
                    "news", getStringValue(row, "news"),
                    "newsId", getStringValue(row, "newsId"),
                    "entity", getStringValue(row, "entity"),
                    "types", getStringValue(row, "types"),
                    "relation", getStringValue(row, "relation")
                );
            })
            .toList();
    }

    @GET
    @Path("/path/{newsId}")
    public List<Object> path(@PathParam("newsId") String id) {
        return graphService.query("""
            MATCH p = (n:NewsEvent {id: $id})-[*1..4]->(x)
            RETURN p
            """, Map.of("id", id));
    }

    @GET
    @Path("/entities")
    public List<Map<String, Object>> entities() {
        List<Object> results = graphService.query("""
            MATCH (e)
            WHERE NOT e:NewsEvent
            RETURN e.name AS name, labels(e) AS types
            LIMIT 200
            """);

        return results.stream()
            .filter(r -> r instanceof Map)
            .map(r -> {
                @SuppressWarnings("unchecked")
                Map<String, Object> row = (Map<String, Object>) r;
                return Map.<String, Object>of(
                    "name", getStringValue(row, "name"),
                    "types", getStringValue(row, "types")
                );
            })
            .toList();
    }

    @GET
    @Path("/stats")
    public Map<String, Object> stats() {
        List<Object> newsCount = graphService.query("MATCH (n:NewsEvent) RETURN count(n) AS count");
        List<Object> entityCount = graphService.query("MATCH (e) WHERE NOT e:NewsEvent RETURN count(e) AS count");
        List<Object> relationCount = graphService.query("MATCH ()-[r]->() RETURN count(r) AS count");

        return Map.of(
            "newsEvents", extractCount(newsCount),
            "entities", extractCount(entityCount),
            "relations", extractCount(relationCount)
        );
    }

    @POST
    @Path("/refresh")
    public Response refresh() {
        ingestionService.ingest();
        return Response.ok(Map.of("status", "Ingestion triggered")).build();
    }

    private String getStringValue(Map<String, Object> row, String key) {
        Object value = row.get(key);
        if (value == null) return "";
        if (value instanceof byte[]) return new String((byte[]) value);
        return value.toString();
    }

    private long extractCount(List<Object> result) {
        if (result.isEmpty()) return 0;
        Object first = result.get(0);
        if (first instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> row = (Map<String, Object>) first;
            Object count = row.get("count");
            if (count == null) count = row.values().stream().findFirst().orElse(0);
            if (count instanceof Long) return (Long) count;
            if (count instanceof Integer) return ((Integer) count).longValue();
            if (count instanceof String) return Long.parseLong((String) count);
            if (count instanceof byte[]) return Long.parseLong(new String((byte[]) count));
        }
        return 0;
    }
}
