package com.example.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@ApplicationScoped
public class EntityResolver {

    private static final Logger LOG = Logger.getLogger(EntityResolver.class);
    private static final String ALIAS_HASH_KEY = "news_graph:entity_aliases";

    @ConfigProperty(name = "llm.api.url", defaultValue = "http://localhost:11434/api/generate")
    String llmApiUrl;

    @ConfigProperty(name = "llm.model", defaultValue = "llama3.2")
    String llmModel;

    @ConfigProperty(name = "falkordb.host", defaultValue = "localhost")
    String redisHost;

    @ConfigProperty(name = "falkordb.port", defaultValue = "6379")
    int redisPort;

    private JedisPool jedisPool;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build();

    // =========================================================================
    // APPROACH 2: Acronym/Alias Table (now dynamic and persistent)
    // =========================================================================
    private final Map<String, String> aliasTable = new ConcurrentHashMap<>();

    @PostConstruct
    void init() {
        jedisPool = new JedisPool(redisHost, redisPort);
        loadDefaultAliases();
        loadPersistedAliases();
        LOG.info("EntityResolver initialized with " + aliasTable.size() + " aliases");
    }

    private void loadDefaultAliases() {
        // Central Banks
        aliasTable.put("fed", "Federal Reserve");
        aliasTable.put("the fed", "Federal Reserve");
        aliasTable.put("federal reserve bank", "Federal Reserve");
        aliasTable.put("us federal reserve", "Federal Reserve");
        aliasTable.put("ecb", "European Central Bank");
        aliasTable.put("boe", "Bank of England");
        aliasTable.put("boj", "Bank of Japan");
        aliasTable.put("pboc", "People's Bank of China");
        aliasTable.put("rba", "Reserve Bank of Australia");
        aliasTable.put("snb", "Swiss National Bank");

        // Major Companies
        aliasTable.put("msft", "Microsoft");
        aliasTable.put("aapl", "Apple");
        aliasTable.put("googl", "Alphabet");
        aliasTable.put("goog", "Alphabet");
        aliasTable.put("google", "Alphabet");
        aliasTable.put("amzn", "Amazon");
        aliasTable.put("meta", "Meta Platforms");
        aliasTable.put("facebook", "Meta Platforms");
        aliasTable.put("fb", "Meta Platforms");
        aliasTable.put("tsla", "Tesla");
        aliasTable.put("nvda", "NVIDIA");
        aliasTable.put("jpm", "JPMorgan Chase");
        aliasTable.put("jp morgan", "JPMorgan Chase");
        aliasTable.put("jpmorgan", "JPMorgan Chase");
        aliasTable.put("gs", "Goldman Sachs");
        aliasTable.put("ms", "Morgan Stanley");
        aliasTable.put("bac", "Bank of America");
        aliasTable.put("bofa", "Bank of America");
        aliasTable.put("wfc", "Wells Fargo");
        aliasTable.put("c", "Citigroup");
        aliasTable.put("citi", "Citigroup");

        // Governments
        aliasTable.put("us government", "United States Government");
        aliasTable.put("us", "United States");
        aliasTable.put("usa", "United States");
        aliasTable.put("uk", "United Kingdom");
        aliasTable.put("britain", "United Kingdom");
        aliasTable.put("eu", "European Union");

        // Economic Indicators
        aliasTable.put("gdp", "Gross Domestic Product");
        aliasTable.put("cpi", "Consumer Price Index");
        aliasTable.put("ppi", "Producer Price Index");
        aliasTable.put("pce", "Personal Consumption Expenditures");

        // Political Figures (common shorthand references)
        aliasTable.put("trump", "Donald Trump");
        aliasTable.put("biden", "Joe Biden");
        aliasTable.put("president trump", "Donald Trump");
        aliasTable.put("president biden", "Joe Biden");
        aliasTable.put("musk", "Elon Musk");
        aliasTable.put("bezos", "Jeff Bezos");
        aliasTable.put("zuckerberg", "Mark Zuckerberg");
        aliasTable.put("cook", "Tim Cook");
        aliasTable.put("nadella", "Satya Nadella");
        aliasTable.put("pichai", "Sundar Pichai");
    }

    /**
     * Load persisted aliases from Redis
     */
    private void loadPersistedAliases() {
        try (Jedis jedis = jedisPool.getResource()) {
            Map<String, String> persisted = jedis.hgetAll(ALIAS_HASH_KEY);
            if (persisted != null && !persisted.isEmpty()) {
                aliasTable.putAll(persisted);
                LOG.info("Loaded " + persisted.size() + " persisted aliases from Redis");
            }
        } catch (Exception e) {
            LOG.warn("Failed to load persisted aliases: " + e.getMessage());
        }
    }

    /**
     * Add a new alias and persist it
     */
    public void learnAlias(String alias, String canonicalName) {
        String normalizedAlias = alias.toLowerCase().trim();

        // Don't add if it's the same as canonical or already exists with same value
        if (normalizedAlias.equalsIgnoreCase(canonicalName) ||
            canonicalName.equals(aliasTable.get(normalizedAlias))) {
            return;
        }

        aliasTable.put(normalizedAlias, canonicalName);
        persistAlias(normalizedAlias, canonicalName);
        LOG.info("Learned new alias: '" + alias + "' -> '" + canonicalName + "'");
    }

    /**
     * Persist a single alias to Redis
     */
    private void persistAlias(String alias, String canonicalName) {
        try (Jedis jedis = jedisPool.getResource()) {
            jedis.hset(ALIAS_HASH_KEY, alias, canonicalName);
        } catch (Exception e) {
            LOG.warn("Failed to persist alias: " + e.getMessage());
        }
    }

    /**
     * Get all known aliases (for debugging/admin)
     */
    public Map<String, String> getAllAliases() {
        return Map.copyOf(aliasTable);
    }

    /**
     * Main resolution method - tries all approaches in order of speed/cost
     */
    public String resolve(String entityName, String entityType, List<String> existingEntities) {
        if (entityName == null || entityName.isBlank()) {
            return entityName;
        }

        String normalized = normalizeName(entityName);
        LOG.debug("Resolving entity: " + entityName + " (normalized: " + normalized + ")");

        // 1. Check alias table first (fastest)
        Optional<String> aliasMatch = resolveByAlias(normalized);
        if (aliasMatch.isPresent()) {
            LOG.debug("Alias match: " + entityName + " -> " + aliasMatch.get());
            return aliasMatch.get();
        }

        // 2. Try fuzzy matching against existing entities
        Optional<String> fuzzyMatch = resolveByFuzzyMatch(normalized, existingEntities, 0.85);
        if (fuzzyMatch.isPresent()) {
            LOG.debug("Fuzzy match: " + entityName + " -> " + fuzzyMatch.get());
            // Learn this alias for future lookups
            learnAlias(normalized, fuzzyMatch.get());
            return fuzzyMatch.get();
        }

        // 3. Use LLM for uncertain cases (if we have potential matches)
        List<String> potentialMatches = findPotentialMatches(normalized, existingEntities, 0.6);
        if (!potentialMatches.isEmpty()) {
            Optional<String> llmMatch = resolveByLlm(entityName, entityType, potentialMatches);
            if (llmMatch.isPresent()) {
                LOG.debug("LLM match: " + entityName + " -> " + llmMatch.get());
                // Learn this alias for future lookups (LLM confirmed it)
                learnAlias(normalized, llmMatch.get());
                return llmMatch.get();
            }
        }

        // No match found, return normalized name
        return normalized;
    }

    // =========================================================================
    // APPROACH 1: Fuzzy String Matching (Levenshtein Distance)
    // =========================================================================

    private Optional<String> resolveByFuzzyMatch(String name, List<String> existingEntities, double threshold) {
        String bestMatch = null;
        double bestSimilarity = 0;

        for (String existing : existingEntities) {
            double similarity = calculateSimilarity(name.toLowerCase(), existing.toLowerCase());
            if (similarity > bestSimilarity && similarity >= threshold) {
                bestSimilarity = similarity;
                bestMatch = existing;
            }
        }

        return Optional.ofNullable(bestMatch);
    }

    private List<String> findPotentialMatches(String name, List<String> existingEntities, double threshold) {
        return existingEntities.stream()
            .filter(existing -> calculateSimilarity(name.toLowerCase(), existing.toLowerCase()) >= threshold)
            .toList();
    }

    /**
     * Calculate similarity using Jaro-Winkler algorithm (better for names than Levenshtein)
     * Also handles substring matching for cases like "Trump" vs "Donald Trump"
     */
    private double calculateSimilarity(String s1, String s2) {
        if (s1.equals(s2)) return 1.0;
        if (s1.isEmpty() || s2.isEmpty()) return 0.0;

        // Check for substring match (min 4 chars to avoid false positives)
        // If shorter string is contained in longer, boost similarity
        String shorter = s1.length() <= s2.length() ? s1 : s2;
        String longer = s1.length() > s2.length() ? s1 : s2;

        if (shorter.length() >= 4 && longer.contains(shorter)) {
            // If it's a last name match in a full name, high confidence
            String[] longerParts = longer.split("\\s+");
            for (String part : longerParts) {
                if (part.equalsIgnoreCase(shorter)) {
                    return 0.95; // Very high match for last name matching
                }
            }
            // General substring match
            return 0.85;
        }

        // Use Jaro-Winkler similarity
        return jaroWinklerSimilarity(s1, s2);
    }

    private double jaroWinklerSimilarity(String s1, String s2) {
        double jaro = jaroSimilarity(s1, s2);

        // Find common prefix (up to 4 chars)
        int prefixLength = 0;
        int maxPrefix = Math.min(4, Math.min(s1.length(), s2.length()));
        for (int i = 0; i < maxPrefix; i++) {
            if (s1.charAt(i) == s2.charAt(i)) {
                prefixLength++;
            } else {
                break;
            }
        }

        // Winkler modification: boost score for common prefix
        return jaro + (prefixLength * 0.1 * (1 - jaro));
    }

    private double jaroSimilarity(String s1, String s2) {
        int len1 = s1.length();
        int len2 = s2.length();

        if (len1 == 0 && len2 == 0) return 1.0;

        int matchDistance = Math.max(len1, len2) / 2 - 1;
        if (matchDistance < 0) matchDistance = 0;

        boolean[] s1Matches = new boolean[len1];
        boolean[] s2Matches = new boolean[len2];

        int matches = 0;
        int transpositions = 0;

        // Find matches
        for (int i = 0; i < len1; i++) {
            int start = Math.max(0, i - matchDistance);
            int end = Math.min(i + matchDistance + 1, len2);

            for (int j = start; j < end; j++) {
                if (s2Matches[j] || s1.charAt(i) != s2.charAt(j)) continue;
                s1Matches[i] = true;
                s2Matches[j] = true;
                matches++;
                break;
            }
        }

        if (matches == 0) return 0.0;

        // Count transpositions
        int k = 0;
        for (int i = 0; i < len1; i++) {
            if (!s1Matches[i]) continue;
            while (!s2Matches[k]) k++;
            if (s1.charAt(i) != s2.charAt(k)) transpositions++;
            k++;
        }

        return ((double) matches / len1 +
                (double) matches / len2 +
                (double) (matches - transpositions / 2) / matches) / 3.0;
    }

    // =========================================================================
    // APPROACH 2: Alias Table Lookup
    // =========================================================================

    private Optional<String> resolveByAlias(String name) {
        String lookup = name.toLowerCase().trim();
        return Optional.ofNullable(aliasTable.get(lookup));
    }

    // =========================================================================
    // APPROACH 3: LLM-Based Resolution
    // =========================================================================

    private Optional<String> resolveByLlm(String entityName, String entityType, List<String> candidates) {
        if (candidates.isEmpty()) {
            return Optional.empty();
        }

        try {
            String prompt = buildLlmPrompt(entityName, entityType, candidates);
            String response = callLlm(prompt);
            return parseLlmResponse(response, candidates);
        } catch (Exception e) {
            LOG.warn("LLM entity resolution failed: " + e.getMessage());
            return Optional.empty();
        }
    }

    private String buildLlmPrompt(String entityName, String entityType, List<String> candidates) {
        return """
            You are an entity resolution system. Determine if the NEW entity refers to the same real-world entity as any of the EXISTING entities.

            NEW ENTITY: "%s" (type: %s)

            EXISTING ENTITIES:
            %s

            If the new entity matches an existing one, respond with ONLY the exact name of the matching existing entity.
            If there is no match, respond with ONLY the word "NONE".

            Do not explain. Just respond with the matching entity name or "NONE".
            """.formatted(
                entityName,
                entityType,
                String.join("\n", candidates.stream().map(c -> "- " + c).toList())
            );
    }

    private String callLlm(String prompt) throws Exception {
        String requestBody = objectMapper.writeValueAsString(Map.of(
            "model", llmModel,
            "prompt", prompt,
            "stream", false
        ));

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create(llmApiUrl))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofSeconds(30))
            .POST(HttpRequest.BodyPublishers.ofString(requestBody))
            .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() != 200) {
            throw new RuntimeException("LLM API returned status: " + response.statusCode());
        }

        JsonNode responseJson = objectMapper.readTree(response.body());
        return responseJson.get("response").asText().trim();
    }

    private Optional<String> parseLlmResponse(String response, List<String> candidates) {
        String cleaned = response.trim().replaceAll("^\"|\"$", "");

        if (cleaned.equalsIgnoreCase("NONE") || cleaned.equalsIgnoreCase("none")) {
            return Optional.empty();
        }

        // Check if response matches any candidate
        for (String candidate : candidates) {
            if (candidate.equalsIgnoreCase(cleaned)) {
                return Optional.of(candidate);
            }
        }

        // Fuzzy match the response against candidates
        return candidates.stream()
            .filter(c -> calculateSimilarity(c.toLowerCase(), cleaned.toLowerCase()) > 0.9)
            .findFirst();
    }

    // =========================================================================
    // Utility Methods
    // =========================================================================

    private String normalizeName(String name) {
        if (name == null) return "";
        return name
            .trim()
            .replaceAll("(?i)\\s+(Inc\\.?|Corp\\.?|Ltd\\.?|LLC|PLC|Co\\.?|Company|Corporation)$", "")
            .replaceAll("(?i)^The\\s+", "")
            .replaceAll("\\s+", " ")
            .trim();
    }
}
