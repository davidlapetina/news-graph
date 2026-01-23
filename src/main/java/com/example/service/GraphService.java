package com.example.service;

import com.example.model.EntityNode;
import com.example.model.ExtractedGraph;
import com.example.model.NewsItem;
import com.example.model.RelationEdge;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@ApplicationScoped
public class GraphService {

    private static final Logger LOG = Logger.getLogger(GraphService.class);

    @Inject
    EntityResolver entityResolver;

    @ConfigProperty(name = "falkordb.host", defaultValue = "localhost")
    String host;

    @ConfigProperty(name = "falkordb.port", defaultValue = "6379")
    int port;

    @ConfigProperty(name = "falkordb.graph.name", defaultValue = "news_graph")
    String graphName;

    private JedisPool jedisPool;
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    @PostConstruct
    void init() {
        JedisPoolConfig poolConfig = new JedisPoolConfig();
        poolConfig.setMaxTotal(10);
        poolConfig.setMaxIdle(5);
        jedisPool = new JedisPool(poolConfig, host, port);
        LOG.info("FalkorDB connection pool initialized: " + host + ":" + port);
    }

    @PreDestroy
    void cleanup() {
        if (jedisPool != null) {
            jedisPool.close();
        }
    }

    public boolean hasNewsItem(String newsId) {
        String query = "MATCH (n:NewsEvent {id: $id}) RETURN n LIMIT 1";
        List<Object> result = query(query, Map.of("id", newsId));
        return !result.isEmpty();
    }

    public void store(NewsItem item, ExtractedGraph graph) {
        createNewsNode(item);

        // Get existing entities for resolution
        List<String> existingEntities = getExistingEntityNames();

        // Resolve and store entities
        Map<String, String> resolvedNames = new HashMap<>();
        for (EntityNode entity : graph.entities()) {
            String resolved = entityResolver.resolve(entity.name(), entity.type(), existingEntities);
            resolvedNames.put(entity.name(), resolved);
            mergeEntity(new EntityNode(resolved, entity.type()), entity.name());
            // Add to existing for subsequent resolutions
            if (!existingEntities.contains(resolved)) {
                existingEntities.add(resolved);
            }
        }

        // Store relations with resolved names
        for (RelationEdge rel : graph.relations()) {
            String resolvedSource = resolvedNames.getOrDefault(rel.source(), rel.source());
            String resolvedTarget = resolvedNames.getOrDefault(rel.target(), rel.target());
            mergeRelation(new RelationEdge(resolvedSource, resolvedTarget, rel.type()));
        }

        // Link news to resolved entities
        linkNewsToEntities(item, resolvedNames.values().stream().toList());
    }

    public List<String> getExistingEntityNames() {
        List<Object> results = query("MATCH (e) WHERE NOT e:NewsEvent RETURN e.name AS name LIMIT 1000");
        // Return mutable list so we can add new entities during resolution
        return new ArrayList<>(results.stream()
            .filter(r -> r instanceof Map)
            .map(r -> {
                @SuppressWarnings("unchecked")
                Map<String, Object> row = (Map<String, Object>) r;
                Object name = row.get("name");
                return name != null ? name.toString() : null;
            })
            .filter(name -> name != null && !name.isBlank())
            .toList());
    }

    private void createNewsNode(NewsItem item) {
        String publishedAt = item.publishedDate() != null
            ? DATE_FORMAT.format(item.publishedDate().toInstant().atZone(ZoneId.systemDefault()).toLocalDateTime())
            : "";

        String query = """
            MERGE (n:NewsEvent {id: $id})
            ON CREATE SET n.title = $title, n.content = $content, n.publishedAt = $publishedAt
            """;

        executeQuery(query, Map.of(
            "id", item.id(),
            "title", item.title(),
            "content", item.content() != null ? item.content().substring(0, Math.min(item.content().length(), 500)) : "",
            "publishedAt", publishedAt
        ));
    }

    private void mergeEntity(EntityNode entity, String originalName) {
        String safeType = validateLabel(entity.type());
        // First, merge on Entity base label (name-based deduplication)
        // Then add the specific type as an additional label
        String query = """
            MERGE (e:Entity {name: $name})
            ON CREATE SET e.aliases = [$original]
            SET e:%s
            """.formatted(safeType);
        executeQuery(query, Map.of("name", entity.name(), "original", originalName));
    }

    private void mergeRelation(RelationEdge relation) {
        String safeRelType = validateLabel(relation.type());
        String query = """
            MATCH (source {name: $source})
            MATCH (target {name: $target})
            MERGE (source)-[r:%s]->(target)
            """.formatted(safeRelType);

        executeQuery(query, Map.of(
            "source", relation.source(),
            "target", relation.target()
        ));
    }

    private void linkNewsToEntities(NewsItem item, List<String> entityNames) {
        for (String entityName : entityNames) {
            String query = """
                MATCH (n:NewsEvent {id: $newsId})
                MATCH (e {name: $entityName})
                MERGE (n)-[r:MENTIONS]->(e)
                """;
            executeQuery(query, Map.of(
                "newsId", item.id(),
                "entityName", entityName
            ));
        }
    }

    public List<Object> query(String cypherQuery) {
        return query(cypherQuery, Map.of());
    }

    public List<Object> query(String cypherQuery, Map<String, Object> params) {
        try (Jedis jedis = jedisPool.getResource()) {
            String parameterizedQuery = substituteParams(cypherQuery, params);
            Object result = jedis.sendCommand(() -> "GRAPH.QUERY".getBytes(),
                graphName.getBytes(),
                parameterizedQuery.getBytes());
            return parseResult(result);
        } catch (Exception e) {
            LOG.error("Failed to execute query: " + cypherQuery, e);
            return List.of();
        }
    }

    private void executeQuery(String cypherQuery, Map<String, Object> params) {
        try (Jedis jedis = jedisPool.getResource()) {
            String parameterizedQuery = substituteParams(cypherQuery, params);
            jedis.sendCommand(() -> "GRAPH.QUERY".getBytes(),
                graphName.getBytes(),
                parameterizedQuery.getBytes());
        } catch (Exception e) {
            LOG.error("Failed to execute query: " + cypherQuery, e);
        }
    }

    private String substituteParams(String query, Map<String, Object> params) {
        String result = query;
        for (Map.Entry<String, Object> entry : params.entrySet()) {
            Object val = entry.getValue();
            String escaped;
            if (val == null) {
                escaped = "null";
            } else if (val instanceof Number) {
                escaped = val.toString();
            } else if (val instanceof Boolean) {
                escaped = val.toString();
            } else {
                escaped = "'" + escapeCypherString(val.toString()) + "'";
            }
            result = result.replace("$" + entry.getKey(), escaped);
        }
        return result;
    }

    /**
     * Escape string for safe inclusion in Cypher query.
     * Handles all special characters that could break out of string literals.
     */
    private String escapeCypherString(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length() + 16);
        for (char c : value.toCharArray()) {
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '\'' -> sb.append("\\'");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\0' -> sb.append(""); // Skip null chars
                default -> {
                    // Skip other control characters
                    if (c >= 32 || c == '\n' || c == '\r' || c == '\t') {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    /**
     * Validate that a label/type name is safe for use in Cypher.
     * Labels must be alphanumeric with underscores only.
     */
    private String validateLabel(String label) {
        if (label == null || label.isBlank()) {
            throw new IllegalArgumentException("Label cannot be null or blank");
        }
        // Only allow alphanumeric and underscore
        if (!label.matches("^[a-zA-Z][a-zA-Z0-9_]*$")) {
            throw new IllegalArgumentException("Invalid label: " + label + ". Must be alphanumeric starting with letter.");
        }
        return label;
    }

    @SuppressWarnings("unchecked")
    private List<Object> parseResult(Object result) {
        List<Object> rows = new ArrayList<>();
        if (result instanceof List<?> resultList && resultList.size() >= 2) {
            // FalkorDB returns: [headers, data_rows, statistics]
            // Index 0 = headers (column names)
            // Index 1 = data rows
            // Index 2 = statistics

            List<String> headers = new ArrayList<>();
            if (resultList.get(0) instanceof List<?> headerList) {
                for (Object h : headerList) {
                    if (h instanceof byte[]) {
                        headers.add(new String((byte[]) h));
                    } else if (h instanceof String) {
                        headers.add((String) h);
                    } else {
                        headers.add(String.valueOf(h));
                    }
                }
            }

            if (resultList.get(1) instanceof List<?> dataList) {
                for (Object row : dataList) {
                    if (row instanceof List<?> rowList) {
                        Map<String, Object> rowMap = new HashMap<>();
                        for (int i = 0; i < rowList.size(); i++) {
                            String colName = i < headers.size() ? headers.get(i) : "col" + i;
                            Object cell = rowList.get(i);
                            if (cell instanceof byte[]) {
                                rowMap.put(colName, new String((byte[]) cell));
                            } else if (cell instanceof List<?> cellList) {
                                // Handle array values (like labels())
                                List<String> values = new ArrayList<>();
                                for (Object item : cellList) {
                                    if (item instanceof byte[]) {
                                        values.add(new String((byte[]) item));
                                    } else {
                                        values.add(String.valueOf(item));
                                    }
                                }
                                rowMap.put(colName, String.join(",", values));
                            } else {
                                rowMap.put(colName, cell);
                            }
                        }
                        rows.add(rowMap);
                    }
                }
            }
        }
        LOG.debug("Parsed " + rows.size() + " rows from FalkorDB result");
        return rows;
    }
}
