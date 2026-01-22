package com.example.service;

import com.example.model.EntityNode;
import com.example.model.ExtractedGraph;
import com.example.model.NewsItem;
import com.example.model.RelationEdge;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@ApplicationScoped
public class GraphService {

    private static final Logger LOG = Logger.getLogger(GraphService.class);

    @ConfigProperty(name = "falkordb.host", defaultValue = "localhost")
    String host;

    @ConfigProperty(name = "falkordb.port", defaultValue = "6379")
    int port;

    @ConfigProperty(name = "falkordb.graph.name", defaultValue = "news_graph")
    String graphName;

    private JedisPool jedisPool;
    private final SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss");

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
        graph.entities().forEach(this::mergeEntity);
        graph.relations().forEach(rel -> mergeRelation(item, rel));
        linkNewsToEntities(item, graph.entities());
    }

    private void createNewsNode(NewsItem item) {
        String publishedAt = item.publishedDate() != null
            ? dateFormat.format(item.publishedDate())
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

    private void mergeEntity(EntityNode entity) {
        String query = "MERGE (e:" + entity.type() + " {name: $name})";
        executeQuery(query, Map.of("name", entity.name()));
    }

    private void mergeRelation(NewsItem item, RelationEdge relation) {
        String query = """
            MATCH (source {name: $source})
            MATCH (target {name: $target})
            MERGE (source)-[r:%s]->(target)
            """.formatted(relation.type());

        executeQuery(query, Map.of(
            "source", relation.source(),
            "target", relation.target()
        ));
    }

    private void linkNewsToEntities(NewsItem item, List<EntityNode> entities) {
        for (EntityNode entity : entities) {
            String query = """
                MATCH (n:NewsEvent {id: $newsId})
                MATCH (e {name: $entityName})
                MERGE (n)-[r:MENTIONS]->(e)
                """;
            executeQuery(query, Map.of(
                "newsId", item.id(),
                "entityName", entity.name()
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
            String value = escapeString(entry.getValue().toString());
            result = result.replace("$" + entry.getKey(), "'" + value + "'");
        }
        return result;
    }

    private String escapeString(String value) {
        return value
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r");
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
