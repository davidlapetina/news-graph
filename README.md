# News Graph POC

A simple Proof of Concept demonstrating the integration of **LLM-based entity extraction** with a **graph database** for news analysis and visualization.

## Overview

This project ingests news articles from RSS feeds, uses a Large Language Model (LLM) to extract entities and relationships, stores them in FalkorDB (a graph database), and visualizes the resulting knowledge graph using Cytoscape.js.

**This is a POC / educational project** - not intended for production use.

## Architecture

```
┌─────────────┐     ┌─────────────┐     ┌─────────────┐     ┌─────────────┐
│  RSS Feeds  │────▶│   Quarkus   │────▶│     LLM     │────▶│  FalkorDB   │
│  (5 sources)│     │   Backend   │     │  (Ollama)   │     │   (Graph)   │
└─────────────┘     └─────────────┘     └─────────────┘     └─────────────┘
                           │
                           ▼
                    ┌─────────────┐
                    │ Cytoscape.js│
                    │  Frontend   │
                    └─────────────┘
```

## Features

- **RSS Feed Ingestion**: Fetches news from 5 configurable RSS feeds (BBC, Guardian, NPR, Al Jazeera)
- **LLM Entity Extraction**: Uses an LLM to extract entities (Companies, Governments, People, etc.) and relationships from news articles
- **Entity Resolution**: Multi-strategy deduplication using:
  - Alias table lookup (Redis-persisted)
  - Fuzzy matching (Jaro-Winkler similarity)
  - LLM-based disambiguation for uncertain cases
- **Graph Storage**: Stores entities and relationships in FalkorDB using Cypher queries
- **Web Visualization**: Interactive graph visualization using Cytoscape.js with:
  - Search by entity name
  - Filter by entity type
  - Clickable legend to toggle visibility
  - Entity detail sidebar
  - Trending entities panel
  - Node highlighting and focus
- **Scheduled Updates**: Automatically refreshes feeds every 10 minutes
- **REST API**: Full-featured API for graph queries, search, and filtering

## Tech Stack

- **Backend**: [Quarkus](https://quarkus.io/) (Java 21)
- **Graph Database**: [FalkorDB](https://www.falkordb.com/) (Redis-compatible graph DB)
- **LLM**: Any Ollama-compatible LLM (default: llama3.2)
- **RSS Parsing**: [Rome](https://rometools.github.io/rome/)
- **Frontend**: [Cytoscape.js](https://js.cytoscape.org/)
- **Database Client**: [Jedis](https://github.com/redis/jedis)

## Prerequisites

- Java 21+
- Maven 3.8+
- Docker & Docker Compose
- Ollama (or compatible LLM server)

## Quick Start

### 1. Start Infrastructure

```bash
docker compose up -d
```

This starts:
- FalkorDB on port 6379
- RedisInsight (optional GUI) on port 5540

### 2. Start LLM Server

Using Ollama:
```bash
ollama run llama3.2
```

### 3. Run the Application

```bash
mvn quarkus:dev
```

### 4. Open the Visualization

Navigate to http://localhost:8080

## Configuration

Edit `src/main/resources/application.properties`:

```properties
# FalkorDB connection
falkordb.host=localhost
falkordb.port=6379
falkordb.graph.name=news_graph

# LLM configuration
llm.api.url=http://localhost:11434/api/generate
llm.model=llama3.2
```

## REST API

### Core Endpoints

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/graph/latest` | GET | Get latest news with extracted entities |
| `/api/graph/stats` | GET | Get graph statistics |
| `/api/graph/entities` | GET | List all entities |
| `/api/graph/refresh` | POST | Trigger manual ingestion |
| `/api/graph/path/{newsId}` | GET | Get entity paths from a news item |

### Search & Filter Endpoints

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/graph/search?q=&type=&limit=` | GET | Search entities by name with optional type filter |
| `/api/graph/neighbors/{entityName}` | GET | Get connected entities and related news |
| `/api/graph/path-between?from=&to=&maxHops=` | GET | Find shortest path between two entities |
| `/api/graph/trending?limit=` | GET | Get most mentioned entities |
| `/api/graph/by-type/{type}?limit=` | GET | Filter entities by type |
| `/api/graph/types` | GET | Get entity type counts |

### Alias Management Endpoints

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/graph/aliases` | GET | Get all learned aliases |
| `/api/graph/aliases` | POST | Add a new alias mapping (body: `{alias, canonical}`) |

## Entity Types

The LLM extracts the following entity types:
- Company
- Government
- CentralBank
- Person
- Region
- Sector
- Indicator

## Relationship Types

- MENTIONS
- AFFECTS
- INFLUENCES
- OPERATES_IN
- BELONGS_TO

## Project Structure

```
src/main/java/com/example/
├── config/
│   └── RssConfig.java          # RSS feed configuration
├── model/
│   ├── NewsItem.java           # News article DTO
│   ├── EntityNode.java         # Graph entity
│   ├── RelationEdge.java       # Graph relationship
│   └── ExtractedGraph.java     # LLM extraction result
├── service/
│   ├── RssFetcher.java         # RSS feed parser
│   ├── LlmExtractor.java       # LLM integration
│   ├── GraphService.java       # FalkorDB client
│   ├── EntityResolver.java     # Entity deduplication
│   └── IngestionService.java   # Scheduled ingestion
└── resource/
    └── GraphResource.java      # REST API

src/main/resources/
├── META-INF/resources/
│   ├── index.html              # Web UI
│   └── app.js                  # Cytoscape.js visualization
└── application.properties
```

## Limitations

This is a POC with intentional simplifications:

- No authentication/authorization
- No persistent storage configuration
- Basic error handling
- Async but sequential LLM processing
- No rate limiting on RSS feeds
- Entity extraction quality depends on the LLM model used

## Roadmap

See [todo.md](todo.md) for planned features including:
- Time-based filtering
- Impact/sentiment scoring
- Graph export
- Real-time updates via SSE
- Entity clustering

## License

This project is licensed under the Apache License 2.0 - see the [LICENSE](LICENSE) file for details.

## Contributing

This is a demonstration project. Feel free to fork and adapt for your own experiments.

## Acknowledgments

- Built with [Quarkus](https://quarkus.io/)
- Graph database by [FalkorDB](https://www.falkordb.com/)
- Visualization by [Cytoscape.js](https://js.cytoscape.org/)
