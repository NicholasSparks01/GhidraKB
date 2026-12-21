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
package kb.ui.graph;

import kb.graph.GraphEdge;
import kb.graph.GraphEdge.Relation;
import kb.graph.GraphNode;
import kb.graph.GraphNode.Kind;
import kb.graph.KnowledgeGraph;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * HTML about one node of the Knowledge Graph: what it is, what can be done
 * with it, and everything it's related to, by relationship. Link actions:
 * {@code open}, {@code focus}, {@code expand}, {@code document} and
 * {@code select}, each with a node id.
 */
public final class NodeDetails {

    private static final int LIMIT = 40;

    private NodeDetails() {
    }

    public static String render(GraphNode node, KnowledgeGraph graph) {
        StringBuilder h = new StringBuilder();
        h.append("<div class='title'>").append(KbHtml.esc(node.label())).append("</div>");
        h.append("<div class='muted'>").append(KbHtml.esc(node.detail())).append("</div>");
        List<String> actions = new ArrayList<>();
        actions.add(KbHtml.link("open", node.id(), switch (node.kind()) {
            case PAGE -> "Open page";
            case SUBSYSTEM -> "Show in Subsystem Map";
            case DATATYPE -> "Show data type";
            case FUNCTION, SYMBOL, ADDRESS, BOOKMARK -> "Go to";
        }));
        actions.add(KbHtml.link("focus", node.id(), "Focus on this"));
        if (node.kind() == Kind.FUNCTION) {
            actions.add(KbHtml.link("expand", node.id(), "Show callers and callees"));
            if (graph.edgesOf(node.id()).stream().noneMatch(
                    e -> e.relation() == Relation.LINKS && e.to().equals(node.id()))) {
                actions.add(KbHtml.link("document", node.id(), "Document it\u2026"));
            }
        }
        h.append("<div class='actions'>").append(String.join("<br>", actions)).append("</div>");

        Map<Relation, List<GraphNode>> out = new EnumMap<>(Relation.class);
        Map<Relation, List<GraphNode>> in = new EnumMap<>(Relation.class);
        for (GraphEdge e : graph.edgesOf(node.id())) {
            boolean outgoing = e.from().equals(node.id());
            (outgoing ? out : in).computeIfAbsent(e.relation(), r -> new ArrayList<>())
                    .add(graph.node(outgoing ? e.to() : e.from()));
        }
        for (Relation r : Relation.values()) {
            section(h, outgoing(r), out.get(r));
            section(h, incoming(r), in.get(r));
        }
        if (out.isEmpty() && in.isEmpty()) {
            h.append(KbHtml.heading("Connections"))
                    .append("<div class='muted'>Not connected to anything shown here.</div>");
        }
        return h.toString();
    }

    /** With nothing selected: what's in the graph, and how to use it. */
    public static String overview(KnowledgeGraph graph) {
        StringBuilder h = new StringBuilder("<div class='title'>Knowledge Graph</div>");
        h.append("<div class='muted'>").append(graph.size()).append(graph.size() == 1 ? " item, " : " items, ")
                .append(graph.edges().size()).append(graph.edges().size() == 1 ? " connection" : " connections")
                .append("</div>");
        h.append("<div class='hint'>Click something to see what it's connected to. Double-click opens it; "
                + "right-click for more.</div>");
        List<GraphNode> top = new ArrayList<>(graph.nodes());
        top.removeIf(n -> graph.degree(n.id()) == 0);
        top.sort(Comparator.comparingInt((GraphNode n) -> -graph.degree(n.id())).thenComparing(GraphNode::label));
        if (!top.isEmpty()) {
            h.append(KbHtml.heading("Most connected"));
            for (GraphNode n : top.subList(0, Math.min(10, top.size()))) {
                h.append("<div class='row'>").append(node(n)).append(" <span class='muted'>")
                        .append(graph.degree(n.id())).append("</span></div>");
            }
        }
        List<GraphNode> alone = graph.nodes().stream()
                .filter(n -> n.kind() == Kind.PAGE && graph.degree(n.id()) == 0).toList();
        section(h, "Pages connected to nothing", alone);
        return h.toString();
    }

    private static String outgoing(Relation r) {
        return switch (r) {
            case LINKS -> "Links to";
            case SUBPAGE -> "Sub-pages";
            case CALLS -> "Calls";
            case USES -> "Uses";
            case CONTAINS -> "Contains";
            case MEMBER -> "Includes";
        };
    }

    private static String incoming(Relation r) {
        return switch (r) {
            case LINKS -> "Linked from";
            case SUBPAGE -> "Under";
            case CALLS -> "Called by";
            case USES -> "Used by";
            case CONTAINS -> "Part of";
            case MEMBER -> "In the subsystem";
        };
    }

    private static void section(StringBuilder h, String title, List<GraphNode> nodes) {
        if (nodes == null || nodes.isEmpty()) {
            return;
        }
        List<GraphNode> sorted = new ArrayList<>(nodes);
        sorted.sort(Comparator.comparing(GraphNode::label, String.CASE_INSENSITIVE_ORDER));
        h.append(KbHtml.heading(title + " (" + nodes.size() + ")"));
        for (GraphNode n : sorted.subList(0, Math.min(LIMIT, sorted.size()))) {
            h.append("<div class='row'>").append(node(n)).append("</div>");
        }
        if (sorted.size() > LIMIT) {
            h.append("<div class='muted'>and ").append(sorted.size() - LIMIT).append(" more</div>");
        }
    }

    private static String node(GraphNode n) {
        String type = n.ref() == null ? "subsystem" : n.ref().getType().name().toLowerCase();
        return "<a class='kb-" + type + "' href=\"select:" + KbHtml.enc(n.id()) + "\">" + KbHtml.esc(n.label())
                + "</a>";
    }
}
