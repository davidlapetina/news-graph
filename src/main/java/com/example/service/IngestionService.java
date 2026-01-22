package com.example.service;

import com.example.config.RssConfig;
import com.example.model.ExtractedGraph;
import com.example.model.NewsItem;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.scheduler.Scheduled;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@ApplicationScoped
public class IngestionService {

    private static final Logger LOG = Logger.getLogger(IngestionService.class);

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @Inject
    RssFetcher fetcher;

    @Inject
    LlmExtractor extractor;

    @Inject
    GraphService graphService;

    void onStart(@Observes StartupEvent ev) {
        LOG.info("News Graph POC started - ingestion will run every 10 minutes");
        // Run initial ingestion async in background
        executor.submit(this::ingest);
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
        }
    }

    @Scheduled(every = "60m", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void scheduledIngest() {
        executor.submit(this::ingest);
    }

    public void ingest() {
        LOG.info("Starting RSS feed ingestion...");

        int totalItems = 0;
        int processedItems = 0;

        for (String feed : RssConfig.FEEDS) {
            LOG.info("Fetching feed: " + feed);

            try {
                for (NewsItem item : fetcher.fetch(feed)) {
                    totalItems++;

                    // Skip if already processed (idempotency)
                    if (graphService.hasNewsItem(item.id())) {
                        LOG.debug("Skipping already processed item: " + item.id());
                        continue;
                    }

                    LOG.info("Processing: " + item.title());

                    ExtractedGraph graph = extractor.extract(item);
                    graphService.store(item, graph);

                    processedItems++;
                    LOG.info("Extracted " + graph.entities().size() + " entities and "
                        + graph.relations().size() + " relations");
                }
            } catch (Exception e) {
                LOG.error("Failed to process feed: " + feed, e);
            }
        }

        LOG.info("Ingestion complete. Processed " + processedItems + "/" + totalItems + " items");
    }
}
