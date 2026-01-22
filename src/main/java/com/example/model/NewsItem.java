package com.example.model;

import java.util.Date;

public record NewsItem(
    String id,
    String title,
    String content,
    Date publishedDate
) {}
