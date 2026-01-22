package com.example.model;

import java.util.List;

public record ExtractedGraph(
    List<EntityNode> entities,
    List<RelationEdge> relations
) {}
