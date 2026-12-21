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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import kb.graph.GraphEdge.Relation;
import kb.graph.GraphNode.Kind;
import org.junit.Test;

import java.awt.geom.Point2D;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

/** The graph itself, and where its nodes are placed. */
public class KnowledgeGraphTest {

    private static GraphNode node(String id, Kind kind) {
        return new GraphNode(id, kind, id, "", null);
    }

    /** a - b - c - d, and e on its own. */
    private static KnowledgeGraph chain() {
        KnowledgeGraph.Builder b = new KnowledgeGraph.Builder();
        for (String id : List.of("a", "b", "c", "d", "e")) {
            b.node(node(id, id.equals("b") ? Kind.FUNCTION : Kind.PAGE));
        }
        b.edge("a", "b", Relation.LINKS);
        b.edge("a", "b", Relation.LINKS);
        b.edge("b", "c", Relation.LINKS);
        b.edge("c", "d", Relation.LINKS);
        b.edge("d", "d", Relation.LINKS);
        b.edge("d", "nowhere", Relation.LINKS);
        return b.build();
    }

    private static Set<String> ids(KnowledgeGraph g) {
        return g.nodes().stream().map(GraphNode::id).collect(Collectors.toSet());
    }

    @Test
    public void duplicatesLoopsAndDanglingEdgesAreDropped() {
        KnowledgeGraph g = chain();
        assertEquals(5, g.size());
        assertEquals(3, g.edges().size());
        assertEquals(Set.of("a", "c"), g.neighbors("b"));
        assertEquals(0, g.degree("e"));
        assertEquals(2, g.edgesOf("c").size());
    }

    @Test
    public void aroundReachesBothWaysToTheDepth() {
        assertEquals(Set.of("a", "b", "c"), ids(chain().around("b", 1)));
        assertEquals(Set.of("a", "b", "c", "d"), ids(chain().around("b", 2)));
        assertEquals(Set.of("e"), ids(chain().around("e", 3)));
        assertEquals(0, chain().around("gone", 1).size());
    }

    @Test
    public void filterDropsTheEdgesOfHiddenNodes() {
        KnowledgeGraph pages = chain().filter(n -> n.kind() == Kind.PAGE);
        assertEquals(Set.of("a", "c", "d", "e"), ids(pages));
        assertEquals(1, pages.edges().size());
        KnowledgeGraph g = chain();
        assertSame(g, g.filter(n -> true));
    }

    @Test
    public void layoutIsRepeatableAndPutsRelatedNodesCloser() {
        KnowledgeGraph g = clusters(4, 12);
        Map<String, Point2D> at = ForceLayout.layout(g, Map.of(), () -> false);
        assertEquals(at, ForceLayout.layout(g, Map.of(), () -> false));
        double inside = 0;
        double across = 0;
        for (int c = 0; c < 4; c++) {
            inside += at.get(c + "-0").distance(at.get(c + "-5"));
            across += at.get(c + "-0").distance(at.get((c + 1) % 4 + "-0"));
        }
        assertTrue("inside " + inside + " across " + across, inside < across * 0.6);
        assertTrue(closest(at) > 15);
    }

    @Test
    public void aSmallChangeKeepsTheRestInPlace() {
        KnowledgeGraph before = clusters(4, 12);
        Map<String, Point2D> at = ForceLayout.layout(before, Map.of(), () -> false);
        KnowledgeGraph.Builder b = new KnowledgeGraph.Builder();
        before.nodes().forEach(b::node);
        before.edges().forEach(e -> b.edge(e.from(), e.to(), e.relation()));
        b.node(node("new", Kind.PAGE));
        b.edge("0-0", "new", Relation.LINKS);
        Map<String, Point2D> after = ForceLayout.layout(b.build(), at, () -> false);
        double moved = at.keySet().stream().mapToDouble(id -> at.get(id).distance(after.get(id))).average().orElse(0);
        assertTrue("moved " + moved, moved < 40);
        assertTrue(after.get("new").distance(after.get("0-0")) < 250);
    }

    @Test(timeout = 30_000)
    public void aLargeGraphIsPlacedInSeconds() {
        Random random = new Random(7);
        KnowledgeGraph.Builder b = new KnowledgeGraph.Builder();
        for (int i = 0; i < 4000; i++) {
            b.node(node("n" + i, Kind.PAGE));
        }
        for (int i = 1; i < 4000; i++) {
            b.edge("n" + i, "n" + random.nextInt(i), Relation.LINKS);
            b.edge("n" + i, "n" + random.nextInt(4000), Relation.LINKS);
        }
        long start = System.nanoTime();
        Map<String, Point2D> at = ForceLayout.layout(b.build(), Map.of(), () -> false);
        System.out.println("4,000 nodes placed in " + (System.nanoTime() - start) / 1_000_000 + " ms");
        assertEquals(4000, at.size());
        for (Point2D p : at.values()) {
            assertTrue(Double.isFinite(p.getX()) && Double.isFinite(p.getY()));
        }
    }

    @Test
    public void nodesAtTheSamePointAreSeparated() {
        KnowledgeGraph g = chain();
        Map<String, Point2D> same = new HashMap<>();
        g.nodes().forEach(n -> same.put(n.id(), new Point2D.Double(5, 5)));
        assertTrue(closest(ForceLayout.layout(g, same, () -> false)) > 15);
    }

    private static KnowledgeGraph clusters(int count, int size) {
        KnowledgeGraph.Builder b = new KnowledgeGraph.Builder();
        for (int c = 0; c < count; c++) {
            for (int i = 0; i < size; i++) {
                b.node(node(c + "-" + i, Kind.FUNCTION));
                if (i > 0) {
                    b.edge(c + "-0", c + "-" + i, Relation.CALLS);
                    b.edge(c + "-" + i, c + "-" + (i % (size - 1) + 1), Relation.CALLS);
                }
            }
            if (c > 0) {
                b.edge(c - 1 + "-1", c + "-1", Relation.CALLS);
            }
        }
        return b.build();
    }

    private static double closest(Map<String, Point2D> at) {
        double min = Double.MAX_VALUE;
        List<Point2D> all = List.copyOf(at.values());
        for (int i = 0; i < all.size(); i++) {
            for (int j = 0; j < i; j++) {
                min = Math.min(min, all.get(i).distance(all.get(j)));
            }
        }
        return min;
    }
}
