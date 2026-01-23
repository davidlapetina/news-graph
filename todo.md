# News Graph - Remaining Features

This file tracks features and improvements to be implemented.

## High Priority

### Time-based Filtering
- [ ] Add date range filter to `/api/graph/latest` endpoint
- [ ] Add date picker UI to frontend
- [ ] Filter news events by publish date

### Impact Score System
- [ ] Implement sentiment analysis in LlmExtractor
- [ ] Add impact/sentiment score field to NewsEvent nodes
- [ ] Color-code news nodes by sentiment (positive/negative/neutral)
- [ ] Add impact score to trending entities calculation

### Graph Export
- [ ] Add `/api/graph/export` endpoint (JSON, CSV, GraphML formats)
- [ ] Add export button to frontend UI
- [ ] Include filtered/visible nodes only option

## Medium Priority

### Entity Clustering
- [ ] Implement community detection algorithm (Louvain or similar)
- [ ] Add cluster visualization in Cytoscape.js
- [ ] API endpoint for cluster analysis

### News Timeline View
- [ ] Create timeline visualization component
- [ ] Show entity evolution over time
- [ ] Interactive timeline navigation

### Real-time Updates
- [ ] Implement Server-Sent Events (SSE) for live updates
- [ ] Push new news/entities to connected clients
- [ ] Add notification badge for new content

### Improved Entity Details
- [ ] Show entity statistics (total mentions, first/last seen)
- [ ] Display related entities graph in sidebar
- [ ] Show sentiment trend for entity

## Low Priority

### Authentication & Multi-tenancy
- [ ] Add user authentication (OIDC/OAuth2)
- [ ] Per-user graph views and saved filters
- [ ] Admin panel for alias management

### Performance Optimizations
- [ ] Add Redis caching for frequent queries
- [ ] Implement pagination for large result sets
- [ ] Optimize Cypher queries with indexes
- [ ] Add graph summary endpoint for initial load

### Additional Data Sources
- [ ] Support for Twitter/X API integration
- [ ] SEC filings parser
- [ ] Press release ingestion

### Testing
- [ ] Unit tests for EntityResolver
- [ ] Integration tests for GraphService
- [ ] Frontend E2E tests with Playwright
- [ ] Load testing for concurrent ingestion

## Completed

- [x] SQL injection vulnerability fix (proper Cypher escaping)
- [x] Graph filtering/search API (6 endpoints)
- [x] Frontend search/filter UI
- [x] Entity resolution with fuzzy matching
- [x] LLM-based entity disambiguation
- [x] Dynamic alias learning (persisted to Redis)
- [x] Entity type legend with toggle filtering
- [x] Trending entities panel
- [x] Entity detail sidebar with connected entities

## Notes

- The LLM extraction quality depends heavily on the model used. Consider fine-tuning or using a larger model for better entity/relation extraction.
- FalkorDB indexes should be created for production: `CREATE INDEX ON :NewsEvent(id)`, `CREATE INDEX ON :Company(name)`, etc.
- Consider rate limiting the RSS fetcher to avoid being blocked by news sources.
