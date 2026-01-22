package com.example.config;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;

@ApplicationScoped
public class RssConfig {

    public static final List<String> FEEDS = List.of(
        "https://feeds.bbci.co.uk/news/business/rss.xml",
        "https://feeds.bbci.co.uk/news/world/rss.xml",
        "https://www.theguardian.com/business/rss",
        "https://feeds.npr.org/1006/rss.xml",
        "https://www.aljazeera.com/xml/rss/all.xml"
    );
}
