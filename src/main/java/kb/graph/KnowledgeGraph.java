/*
 * Copyright 2026 GhidraKB contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package kb.graph;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Nodes and the relationships between them. Immutable; made with a
 * {@link Builder}, narrowed with {@link #filter} and {@link #around}.
 */
public final class KnowledgeGraph {

    public static final KnowledgeGraph EMPTY = new Builder().build();

    private final Map<String, GraphNode> nodes;
    private final List<GraphEdge> edges;
    private final Map<String, Set<String>> neighbors = new HashMap<>();

    private KnowledgeGraph(Map<String, GraphNode> nodes, Collection<GraphEdge> edges) {
        this.nodes = Collections.unmodifiableMap(nodes);
        this.edges = List.copyOf(edges);
        for (GraphEdge e : this.edges) {
            neighbors.computeIfAbsent(e.from(), k -> new LinkedHashSet<>()).add(e.to());
            neighbors.computeIfAbsent(e.to(), k -> new LinkedHashSet<>()).add(e.from());
        }
    }

    public Collection<GraphNode> nodes() {
        return nodes.values();
    }

    public List<GraphEdge> edges() {
        return edges;
    }

    public GraphNode node(String id) {
        return nodes.get(id);
    }

    public int size() {
        return nodes.size();
    }

    /** Ids of the nodes joined to this one, in either direction. */
    public Set<String> neighbors(String id) {
        return Collections.unmodifiableSet(neighbors.getOrDefault(id, Set.of()));
    }

    public int degree(String id) {
        return neighbors.getOrDefault(id, Set.of()).size();
    }

    /** The relationships this node is part of. */
    public List<GraphEdge> edgesOf(String id) {
        List<GraphEdge> result = new ArrayList<>();
        for (GraphEdge e : edges) {
            if (e.from().equals(id) || e.to().equals(id)) {
                result.add(e);
            }
        }
        return result;
    }

    /** Only the nodes that pass, and the relationships between them. */
    public KnowledgeGraph filter(Predicate<GraphNode> keep) {
        Map<String, GraphNode> kept = new LinkedHashMap<>();
        for (GraphNode n : nodes.values()) {
            if (keep.test(n)) {
                kept.put(n.id(), n);
            }
        }
        if (kept.size() == nodes.size()) {
            return this;
        }
        List<GraphEdge> keptEdges = new ArrayList<>();
        for (GraphEdge e : edges) {
            if (kept.containsKey(e.from()) && kept.containsKey(e.to())) {
                keptEdges.add(e);
            }
        }
        return new KnowledgeGraph(kept, keptEdges);
    }

    /** The nodes at most {@code depth} relationships away from this one;
     *  empty if there's no such node. */
    public KnowledgeGraph around(String id, int depth) {
        if (!nodes.containsKey(id)) {
            return EMPTY;
        }
        Map<String, Integer> distance = new HashMap<>();
        Deque<String> queue = new ArrayDeque<>();
        distance.put(id, 0);
        queue.add(id);
        while (!queue.isEmpty()) {
            String at = queue.poll();
            int next = distance.get(at) + 1;
            if (next > depth) {
                continue;
            }
            for (String n : neighbors(at)) {
                if (distance.putIfAbsent(n, next) == null) {
                    queue.add(n);
                }
            }
        }
        return filter(n -> distance.containsKey(n.id()));
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof KnowledgeGraph g && nodes.equals(g.nodes) && edges.equals(g.edges);
    }

    @Override
    public int hashCode() {
        return nodes.hashCode();
    }

    /** Collects nodes and relationships; duplicates are dropped. */
    public static final class Builder {
        private final Map<String, GraphNode> nodes = new LinkedHashMap<>();
        private final Set<GraphEdge> edges = new LinkedHashSet<>();

        /** Adds a node unless its id is already there; returns the id. */
        public String node(GraphNode node) {
            nodes.putIfAbsent(node.id(), node);
            return node.id();
        }

        public boolean has(String id) {
            return nodes.containsKey(id);
        }

        /** Adds a relationship (ignored from a node to itself). */
        public void edge(String from, String to, GraphEdge.Relation relation) {
            if (!from.equals(to)) {
                edges.add(new GraphEdge(from, to, relation));
            }
        }

        /** Relationships to nodes that were never added are left out. */
        public KnowledgeGraph build() {
            List<GraphEdge> complete = new ArrayList<>();
            for (GraphEdge e : edges) {
                if (nodes.containsKey(e.from()) && nodes.containsKey(e.to())) {
                    complete.add(e);
                }
            }
            return new KnowledgeGraph(new LinkedHashMap<>(nodes), complete);
        }
    }
}
