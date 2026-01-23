package com.example.resource;

import com.example.service.EntityResolver;
import com.example.service.GraphService;
import com.example.service.IngestionService;
import jakarta.inject.Inject;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Path("/api/graph")
@Produces(MediaType.APPLICATION_JSON)
public class GraphResource {

    @Inject
    GraphService graphService;

    @Inject
    IngestionService ingestionService;

    @Inject
    EntityResolver entityResolver;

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

    @GET
    @Path("/aliases")
    public Map<String, String> getAliases() {
        return entityResolver.getAllAliases();
    }

    @POST
    @Path("/aliases")
    public Response addAlias(Map<String, String> body) {
        String alias = body.get("alias");
        String canonical = body.get("canonical");
        if (alias == null || canonical == null) {
            return Response.status(Response.Status.BAD_REQUEST)
                .entity(Map.of("error", "Both 'alias' and 'canonical' are required"))
                .build();
        }
        entityResolver.learnAlias(alias, canonical);
        return Response.ok(Map.of("status", "Alias added", "alias", alias, "canonical", canonical)).build();
    }

    // =========================================================================
    // Search & Filter Endpoints
    // =========================================================================

    /**
     * Search entities by name with optional type filter
     * GET /api/graph/search?q=apple&type=Company&limit=20
     */
    @GET
    @Path("/search")
    public List<Map<String, Object>> search(
            @QueryParam("q") String query,
            @QueryParam("type") String entityType,
            @QueryParam("limit") @DefaultValue("50") int limit) {

        if (query == null || query.isBlank()) {
            return List.of();
        }

        String searchPattern = "(?i).*" + query.replace("'", "") + ".*";

        String cypher;
        Map<String, Object> params = new HashMap<>();
        params.put("pattern", searchPattern);
        params.put("limit", limit);

        if (entityType != null && !entityType.isBlank()) {
            // Search with type filter
            cypher = """
                MATCH (e)
                WHERE NOT e:NewsEvent AND e.name =~ $pattern AND $type IN labels(e)
                RETURN e.name AS name, labels(e) AS types
                LIMIT $limit
                """;
            params.put("type", entityType);
        } else {
            // Search all entities
            cypher = """
                MATCH (e)
                WHERE NOT e:NewsEvent AND e.name =~ $pattern
                RETURN e.name AS name, labels(e) AS types
                LIMIT $limit
                """;
        }

        return parseEntityResults(graphService.query(cypher, params));
    }

    /**
     * Get neighbors (connected entities) of a given entity
     * GET /api/graph/neighbors/Microsoft
     */
    @GET
    @Path("/neighbors/{entityName}")
    public Map<String, Object> neighbors(@PathParam("entityName") String entityName) {
        // Get outgoing relationships
        List<Object> outgoing = graphService.query("""
            MATCH (e {name: $name})-[r]->(target)
            WHERE NOT target:NewsEvent
            RETURN target.name AS name, labels(target) AS types, type(r) AS relation
            """, Map.of("name", entityName));

        // Get incoming relationships
        List<Object> incoming = graphService.query("""
            MATCH (source)-[r]->(e {name: $name})
            WHERE NOT source:NewsEvent
            RETURN source.name AS name, labels(source) AS types, type(r) AS relation
            """, Map.of("name", entityName));

        // Get news mentioning this entity
        List<Object> news = graphService.query("""
            MATCH (n:NewsEvent)-[r]->(e {name: $name})
            RETURN n.title AS title, n.id AS id, n.publishedAt AS publishedAt
            ORDER BY n.publishedAt DESC
            LIMIT 10
            """, Map.of("name", entityName));

        return Map.of(
            "entity", entityName,
            "outgoing", parseRelationResults(outgoing),
            "incoming", parseRelationResults(incoming),
            "news", parseNewsResults(news)
        );
    }

    /**
     * Find path between two entities
     * GET /api/graph/path-between?from=Microsoft&to=Apple&maxHops=4
     */
    @GET
    @Path("/path-between")
    public List<Map<String, Object>> pathBetween(
            @QueryParam("from") String fromEntity,
            @QueryParam("to") String toEntity,
            @QueryParam("maxHops") @DefaultValue("4") int maxHops) {

        if (fromEntity == null || toEntity == null) {
            return List.of();
        }

        int safeMaxHops = Math.min(maxHops, 6); // Limit to prevent expensive queries

        List<Object> results = graphService.query("""
            MATCH path = shortestPath((a {name: $from})-[*1..%d]-(b {name: $to}))
            UNWIND nodes(path) AS node
            RETURN node.name AS name, labels(node) AS types
            """.formatted(safeMaxHops), Map.of("from", fromEntity, "to", toEntity));

        return parseEntityResults(results);
    }

    /**
     * Get trending entities (most mentioned in recent news)
     * GET /api/graph/trending?limit=10
     */
    @GET
    @Path("/trending")
    public List<Map<String, Object>> trending(
            @QueryParam("limit") @DefaultValue("10") int limit) {

        List<Object> results = graphService.query("""
            MATCH (n:NewsEvent)-[r]->(e)
            WHERE NOT e:NewsEvent
            WITH e, count(n) AS mentions
            RETURN e.name AS name, labels(e) AS types, mentions
            ORDER BY mentions DESC
            LIMIT $limit
            """, Map.of("limit", limit));

        return results.stream()
            .filter(r -> r instanceof Map)
            .map(r -> {
                @SuppressWarnings("unchecked")
                Map<String, Object> row = (Map<String, Object>) r;
                Map<String, Object> result = new HashMap<>();
                result.put("name", getStringValue(row, "name"));
                result.put("types", getStringValue(row, "types"));
                result.put("mentions", row.get("mentions"));
                return result;
            })
            .toList();
    }

    /**
     * Filter graph by entity type
     * GET /api/graph/by-type/Company?limit=50
     */
    @GET
    @Path("/by-type/{type}")
    public List<Map<String, Object>> byType(
            @PathParam("type") String entityType,
            @QueryParam("limit") @DefaultValue("50") int limit) {

        List<Object> results = graphService.query("""
            MATCH (e)
            WHERE $type IN labels(e)
            RETURN e.name AS name, labels(e) AS types
            LIMIT $limit
            """, Map.of("type", entityType, "limit", limit));

        return parseEntityResults(results);
    }

    /**
     * Get entity types with counts
     * GET /api/graph/types
     */
    @GET
    @Path("/types")
    public List<Map<String, Object>> getEntityTypes() {
        List<Object> results = graphService.query("""
            MATCH (e)
            WHERE NOT e:NewsEvent
            UNWIND labels(e) AS type
            WITH type, count(*) AS count
            RETURN type, count
            ORDER BY count DESC
            """);

        return results.stream()
            .filter(r -> r instanceof Map)
            .map(r -> {
                @SuppressWarnings("unchecked")
                Map<String, Object> row = (Map<String, Object>) r;
                Map<String, Object> result = new HashMap<>();
                result.put("type", getStringValue(row, "type"));
                result.put("count", row.get("count"));
                return result;
            })
            .toList();
    }

    // =========================================================================
    // Helper Methods
    // =========================================================================

    private List<Map<String, Object>> parseEntityResults(List<Object> results) {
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

    private List<Map<String, Object>> parseRelationResults(List<Object> results) {
        return results.stream()
            .filter(r -> r instanceof Map)
            .map(r -> {
                @SuppressWarnings("unchecked")
                Map<String, Object> row = (Map<String, Object>) r;
                return Map.<String, Object>of(
                    "name", getStringValue(row, "name"),
                    "types", getStringValue(row, "types"),
                    "relation", getStringValue(row, "relation")
                );
            })
            .toList();
    }

    private List<Map<String, Object>> parseNewsResults(List<Object> results) {
        return results.stream()
            .filter(r -> r instanceof Map)
            .map(r -> {
                @SuppressWarnings("unchecked")
                Map<String, Object> row = (Map<String, Object>) r;
                return Map.<String, Object>of(
                    "title", getStringValue(row, "title"),
                    "id", getStringValue(row, "id"),
                    "publishedAt", getStringValue(row, "publishedAt")
                );
            })
            .toList();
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
