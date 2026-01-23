package com.example.service;

import com.example.model.NewsItem;
import com.rometools.rome.feed.synd.SyndFeed;
import com.rometools.rome.io.SyndFeedInput;
import com.rometools.rome.io.XmlReader;
import jakarta.enterprise.context.ApplicationScoped;
import org.jboss.logging.Logger;

import java.net.URL;
import java.util.Collections;
import java.util.List;

@ApplicationScoped
public class RssFetcher {

    private static final Logger LOG = Logger.getLogger(RssFetcher.class);

    public List<NewsItem> fetch(String url) {
        try (XmlReader reader = new XmlReader(new URL(url))) {
            SyndFeed feed = new SyndFeedInput().build(reader);

            return feed.getEntries().stream()
                .map(e -> new NewsItem(
                    e.getUri() != null ? e.getUri() : e.getLink(),
                    e.getTitle(),
                    e.getDescription() != null
                        ? e.getDescription().getValue()
                        : "",
                    e.getPublishedDate()
                ))
                .toList();
        } catch (Exception e) {
            LOG.error("Failed to fetch RSS feed: " + url, e);
            return Collections.emptyList();
        }
    }
}
