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
import kb.ui.KbTheme;

import javax.swing.Timer;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Draws a {@link KnowledgeGraph}. Bigger nodes have more relationships;
 * pointing at one, or selecting it, fades everything it isn't joined to.
 * Names stay the same size at any zoom, and as many are shown as fit.
 */
public class KnowledgeGraphView extends GraphCanvas {

    public interface Listener {
        /** A node was clicked; null for the background. */
        void nodeSelected(GraphNode node);

        /** A node was double-clicked. */
        void nodeOpened(GraphNode node);

        void nodeMenu(GraphNode node, Point at);
    }

    private static final int MAX_LABELS = 400;
    private static final int MOVE_MS = 450;
    private static final Stroke THIN = new BasicStroke(1f);
    private static final Stroke STRONG = new BasicStroke(2f);
    private static final Stroke DASHED = new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1f,
            new float[] { 5f, 4f }, 0f);
    private static final Stroke DASHED_STRONG = new BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND,
            1f, new float[] { 5f, 4f }, 0f);

    private final Listener listener;
    private KnowledgeGraph graph = KnowledgeGraph.EMPTY;
    private Map<String, Point2D> positions = new HashMap<>();
    private Map<String, Integer> subsystemColors = Map.of();
    private List<GraphNode> byImportance = List.of();
    private String selected;
    /** Search matches; null when not searching. */
    private Set<String> matches;
    private Timer mover;

    public KnowledgeGraphView(Listener listener) {
        this.listener = listener;
    }

    /**
     * Shows a graph. Nodes that were already there glide to their new
     * place.
     *
     * @param fit whether to bring all of it into view
     */
    public void show(KnowledgeGraph newGraph, Map<String, Point2D> newPositions, Map<String, Integer> colors,
            boolean fit) {
        setMessage(null);
        if (mover != null) {
            mover.stop();
        }
        graph = newGraph;
        subsystemColors = colors;
        byImportance = new ArrayList<>(graph.nodes());
        byImportance.sort(Comparator.comparingInt((GraphNode n) -> -weight(n)).thenComparing(GraphNode::label));
        Map<String, Point2D> before = positions;
        positions = new HashMap<>(newPositions);
        if (selected != null && graph.node(selected) == null) {
            selected = null;
        }
        if (fit) {
            fit();
        }
        long moving = graph.nodes().stream().filter(n -> before.containsKey(n.id())).count();
        if (isShowing() && moving > 0) {
            glideFrom(before);
        }
        repaint();
    }

    private void glideFrom(Map<String, Point2D> before) {
        Map<String, Point2D> after = positions;
        Map<String, Point2D> now = new HashMap<>(after);
        positions = now;
        long start = System.nanoTime();
        mover = new Timer(16, null);
        mover.addActionListener(e -> {
            double t = Math.min(1, (System.nanoTime() - start) / 1e6 / MOVE_MS);
            double ease = 1 - Math.pow(1 - t, 3);
            before.forEach((id, from) -> {
                Point2D to = after.get(id);
                if (to != null) {
                    now.put(id, new Point2D.Double(from.getX() + (to.getX() - from.getX()) * ease,
                            from.getY() + (to.getY() - from.getY()) * ease));
                }
            });
            if (t >= 1) {
                mover.stop();
                positions = after;
            }
            repaint();
        });
        mover.start();
    }

    public void showMessage(String text) {
        graph = KnowledgeGraph.EMPTY;
        byImportance = List.of();
        selected = null;
        setMessage(text);
    }

    public KnowledgeGraph graph() {
        return graph;
    }

    /** Where nodes are now, including any the user dragged. */
    public Map<String, Point2D> positions() {
        return Map.copyOf(positions);
    }

    public GraphNode selected() {
        return selected == null ? null : graph.node(selected);
    }

    /** Selects a node (null: none) without telling the listener. */
    public void select(String id, boolean center) {
        selected = id != null && graph.node(id) != null ? id : null;
        Point2D p = selected == null ? null : positions.get(selected);
        if (center && p != null) {
            centerOn(p.getX(), p.getY());
        }
        repaint();
    }

    /** Picks out these nodes; null ends the search. */
    public void setMatches(Set<String> ids) {
        matches = ids;
        repaint();
    }

    // ---- drawing ----

    private int weight(GraphNode n) {
        return graph.degree(n.id()) + (n.kind() == Kind.SUBSYSTEM ? 1000 : 0);
    }

    private double radius(GraphNode n) {
        double r = 5.5 + 1.7 * Math.sqrt(graph.degree(n.id()));
        return n.kind() == Kind.SUBSYSTEM ? Math.min(24, r + 6) : Math.min(18, r);
    }

    private Color color(GraphNode n) {
        return n.kind() == Kind.SUBSYSTEM ? GraphColors.subsystem(subsystemColors.getOrDefault(n.id(), 0))
                : GraphColors.node(n.kind());
    }

    /** The node whose surroundings are picked out: the one pointed at, or
     *  else the selected one. */
    private String center() {
        return hover() instanceof GraphNode n && graph.node(n.id()) != null ? n.id() : selected;
    }

    private boolean isFaded(String id, String center) {
        if (center != null) {
            return !id.equals(center) && !graph.neighbors(center).contains(id);
        }
        return matches != null && !matches.contains(id);
    }

    @Override
    Rectangle2D worldBounds() {
        Rectangle2D b = null;
        for (GraphNode n : graph.nodes()) {
            Point2D p = positions.get(n.id());
            if (p == null) {
                continue;
            }
            Rectangle2D r = new Rectangle2D.Double(p.getX() - 30, p.getY() - 20, 60, 50);
            b = b == null ? r : b.createUnion(r);
        }
        return b;
    }

    @Override
    void paintWorld(Graphics2D g) {
        String center = center();
        // Lines keep their width on screen however far out the view is.
        double thin = Math.max(1, 0.6 / scale());
        for (GraphEdge e : graph.edges()) {
            if (!touches(e, center)) {
                paintEdge(g, e, center != null || matches != null, false, thin);
            }
        }
        if (center != null) {
            for (GraphEdge e : graph.edges()) {
                if (touches(e, center)) {
                    paintEdge(g, e, false, true, thin);
                }
            }
        }
        Color back = KbTheme.background();
        for (int i = byImportance.size() - 1; i >= 0; i--) {
            GraphNode n = byImportance.get(i);
            Point2D p = positions.get(n.id());
            if (p == null) {
                continue;
            }
            double r = radius(n);
            Color fill = color(n);
            if (isFaded(n.id(), center)) {
                fill = GraphColors.faded(fill);
            }
            g.setColor(back); // a ring that keeps lines and overlapping nodes apart
            g.fill(NodeShapes.of(n.kind(), p.getX(), p.getY(), r + 2));
            Shape shape = NodeShapes.of(n.kind(), p.getX(), p.getY(), r);
            g.setColor(fill);
            g.fill(shape);
            if (n.id().equals(selected)) {
                g.setColor(KbTheme.foreground());
                g.setStroke(new BasicStroke((float) Math.max(2, 1.5 / scale())));
                g.draw(NodeShapes.of(n.kind(), p.getX(), p.getY(), r + 3.5));
            }
        }
    }

    private static boolean touches(GraphEdge e, String id) {
        return e.from().equals(id) || e.to().equals(id);
    }

    private void paintEdge(Graphics2D g, GraphEdge e, boolean faded, boolean strong, double width) {
        Point2D a = positions.get(e.from());
        Point2D b = positions.get(e.to());
        if (a == null || b == null) {
            return;
        }
        Color c = strong ? KbTheme.blend(GraphColors.edge(), KbTheme.foreground(), 0.45) : GraphColors.edge();
        g.setColor(faded ? KbTheme.blend(c, KbTheme.background(), 0.7) : c);
        boolean dashed = e.relation() == Relation.USES || e.relation() == Relation.CONTAINS
                || e.relation() == Relation.MEMBER;
        if (width > 1) {
            g.setStroke(new BasicStroke((float) (strong ? width * 2 : width)));
        } else {
            g.setStroke(dashed ? strong ? DASHED_STRONG : DASHED : strong ? STRONG : THIN);
        }
        double d = a.distance(b);
        GraphNode to = graph.node(e.to());
        double stop = radius(to) + 3;
        if (d < stop + 6) {
            return;
        }
        double ux = (b.getX() - a.getX()) / d;
        double uy = (b.getY() - a.getY()) / d;
        double tipX = b.getX() - ux * stop;
        double tipY = b.getY() - uy * stop;
        g.draw(new Line2D.Double(a.getX(), a.getY(), tipX - ux * 3, tipY - uy * 3));
        if (scale() > 0.45 || strong) {
            double size = strong ? 8 : 6;
            Path2D head = new Path2D.Double();
            head.moveTo(tipX, tipY);
            head.lineTo(tipX - ux * size - uy * size * 0.45, tipY - uy * size + ux * size * 0.45);
            head.lineTo(tipX - ux * size + uy * size * 0.45, tipY - uy * size - ux * size * 0.45);
            head.closePath();
            g.fill(head);
        }
    }

    /** Names, most important first, skipping any that would cover another. */
    @Override
    void paintOverlay(Graphics2D g) {
        String center = center();
        Occupied occupied = new Occupied();
        for (GraphNode n : byImportance) {
            Point2D p = positions.get(n.id());
            Point2D s = p == null ? null : toScreen(p.getX(), p.getY());
            if (s != null && s.getX() > -20 && s.getY() > -20 && s.getX() < getWidth() + 20
                    && s.getY() < getHeight() + 20 && !isFaded(n.id(), center)) {
                double r = radius(n) * scale();
                occupied.add(new Rectangle2D.Double(s.getX() - r, s.getY() - r, 2 * r, 2 * r), n);
            }
        }
        List<GraphNode> order = new ArrayList<>();
        if (center != null) {
            order.add(graph.node(center));
        }
        for (GraphNode n : byImportance) {
            if (!n.id().equals(center) && !isFaded(n.id(), center)) {
                order.add(n);
            }
        }
        Font plain = KbTheme.uiFont().deriveFont(KbTheme.uiFont().getSize2D() - 1f);
        Font bold = plain.deriveFont(Font.BOLD);
        int names = 0;
        Rectangle screen = new Rectangle(0, 0, getWidth(), getHeight());
        Color back = KbTheme.background();
        Color halo = new Color(back.getRed(), back.getGreen(), back.getBlue(), 130);
        for (GraphNode n : order) {
            if (names >= MAX_LABELS) {
                break;
            }
            Point2D world = positions.get(n.id());
            if (world == null) {
                continue;
            }
            Point2D p = toScreen(world.getX(), world.getY());
            if (!screen.contains(p)) {
                continue;
            }
            boolean main = n.id().equals(center) || n.kind() == Kind.SUBSYSTEM;
            g.setFont(main ? bold : plain);
            FontMetrics fm = g.getFontMetrics();
            String text = clip(fm, n.label(), 170);
            int w = fm.stringWidth(text);
            Rectangle box = null;
            for (Rectangle at : places(p, radius(n) * scale(), w + 6, fm.getHeight())) {
                if (occupied.isFree(at, n)) {
                    box = at;
                    break;
                }
            }
            if (box == null) {
                if (!main) {
                    continue;
                }
                box = places(p, radius(n) * scale(), w + 6, fm.getHeight()).get(0);
            }
            names++;
            occupied.add(box, null);
            g.setColor(halo);
            g.fillRoundRect(box.x, box.y, box.width, box.height, 6, 6);
            g.setColor(main ? KbTheme.foreground() : KbTheme.blend(KbTheme.foreground(), back, 0.2));
            g.drawString(text, box.x + 3, box.y + fm.getAscent());
        }
    }

    /** Where a name could go: under its node, else above, right or left. */
    private static List<Rectangle> places(Point2D p, double r, int w, int h) {
        int x = (int) p.getX();
        int y = (int) p.getY();
        int gap = (int) r + 4;
        return List.of(new Rectangle(x - w / 2, y + gap, w, h), new Rectangle(x - w / 2, y - gap - h, w, h),
                new Rectangle(x + gap, y - h / 2, w, h), new Rectangle(x - gap - w, y - h / 2, w, h));
    }

    /** What's on screen already -- nodes and names -- by the squares of a
     *  coarse grid, so asking stays quick with thousands of nodes. */
    private static final class Occupied {
        private static final int CELL = 80;

        private record Taken(Rectangle2D area, GraphNode node) {
        }

        private final Map<Long, List<Taken>> cells = new HashMap<>();

        void add(Rectangle2D area, GraphNode node) {
            Taken t = new Taken(area, node);
            forCells(area, key -> {
                cells.computeIfAbsent(key, k -> new ArrayList<>()).add(t);
                return true;
            });
        }

        /** Whether a name for {@code own} here covers nothing else. */
        boolean isFree(Rectangle2D area, GraphNode own) {
            return forCells(area, key -> {
                for (Taken t : cells.getOrDefault(key, List.of())) {
                    if (t.node() != own && t.area().intersects(area)) {
                        return false;
                    }
                }
                return true;
            });
        }

        /** Runs for each square the area touches until one says stop. */
        private static boolean forCells(Rectangle2D area, java.util.function.LongPredicate each) {
            long x1 = (long) Math.floor(area.getMinX() / CELL);
            long x2 = (long) Math.floor(area.getMaxX() / CELL);
            long y1 = (long) Math.floor(area.getMinY() / CELL);
            long y2 = (long) Math.floor(area.getMaxY() / CELL);
            for (long x = x1; x <= x2; x++) {
                for (long y = y1; y <= y2; y++) {
                    if (!each.test(x << 32 ^ (y & 0xffffffffL))) {
                        return false;
                    }
                }
            }
            return true;
        }
    }

    // ---- interaction ----

    @Override
    Object hit(Point2D world) {
        double slack = 3 / scale();
        for (GraphNode n : byImportance) {
            Point2D p = positions.get(n.id());
            if (p != null && p.distance(world) <= radius(n) + slack) {
                return n;
            }
        }
        return null;
    }

    @Override
    void clicked(Object on, int count) {
        GraphNode n = (GraphNode) on;
        if (count == 2 && n != null) {
            listener.nodeOpened(n);
            return;
        }
        selected = n == null ? null : n.id();
        repaint();
        listener.nodeSelected(n);
    }

    @Override
    void menuRequested(Object on, Point at) {
        if (on instanceof GraphNode n) {
            clicked(n, 1);
            listener.nodeMenu(n, at);
        }
    }

    @Override
    boolean canDrag(Object on) {
        return true;
    }

    @Override
    void dragged(Object on, double dx, double dy, Point2D world) {
        if (mover != null && mover.isRunning()) {
            return;
        }
        String id = ((GraphNode) on).id();
        Point2D p = positions.get(id);
        if (p != null) {
            positions.put(id, new Point2D.Double(p.getX() + dx, p.getY() + dy));
        }
    }

    @Override
    String tooltip(Object on) {
        GraphNode n = (GraphNode) on;
        int links = graph.degree(n.id());
        return "<html><b>" + KbHtml.esc(n.label()) + "</b><br>" + KbHtml.esc(n.detail()) + "<br>"
                + links + (links == 1 ? " connection" : " connections") + "</html>";
    }
}
