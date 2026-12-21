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
package kb.mermaid;

import static kb.mermaid.MermaidRenderer.MARGIN;

import java.awt.BasicStroke;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.QuadCurve2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lays out and draws a {@link Flowchart} as layers: cycles are broken by
 * reversing DFS back edges, nodes get longest-path ranks, a few barycenter
 * sweeps order each rank to cut crossings, and each node is then placed
 * under the average of its predecessors where there's room. Edges that
 * skip ranks, run backwards, or pair with an opposite edge are drawn
 * curved so they don't overlap.
 */
final class FlowchartPainter {

    private final Flowchart chart;
    private final MermaidRenderer.Palette p;
    private final Font font;
    private final FontMetrics fm;
    private final List<Flowchart.Node> nodes;
    private final Map<String, Integer> index = new HashMap<>();
    final Rectangle2D[] boxes;
    final int[] rank;
    double width;
    double height;
    /** Labels already drawn, and the nodes: where a new label mustn't go. */
    private final List<Rectangle2D> taken = new ArrayList<>();

    FlowchartPainter(Flowchart chart, MermaidRenderer.Palette p, Font font) {
        this.chart = chart;
        this.p = p;
        this.font = font;
        this.fm = MermaidRenderer.metrics(font);
        this.nodes = chart.nodes();
        for (int i = 0; i < nodes.size(); i++) {
            index.put(nodes.get(i).id(), i);
        }
        boxes = new Rectangle2D[nodes.size()];
        rank = new int[nodes.size()];
        layout();
    }

    int indexOf(String id) {
        return index.get(id);
    }

    private double[] size(Flowchart.Node n) {
        double tw = MermaidRenderer.textWidth(fm, n.label());
        double th = MermaidRenderer.textHeight(fm, n.label());
        return switch (n.shape()) {
            case CIRCLE -> {
                double d = Math.max(tw, th) + 26;
                yield new double[] { d, d };
            }
            case DIAMOND -> new double[] { tw * 1.25 + th + 30, th * 1.6 + Math.min(tw * 0.3, 40) + 16 };
            case STADIUM, HEXAGON -> new double[] { tw + th + 28, th + 18 };
            case CYLINDER -> new double[] { tw + 28, th + 32 };
            case SUBROUTINE, PARALLELOGRAM, ASYMMETRIC -> new double[] { tw + 44, th + 18 };
            default -> new double[] { tw + 28, th + 18 };
        };
    }

    private void layout() {
        int n = nodes.size();
        boolean horizontal = chart.direction() == Flowchart.Direction.LR
                || chart.direction() == Flowchart.Direction.RL;

        List<List<Integer>> out = lists(n);
        for (Flowchart.Edge e : chart.edges()) {
            int a = index.get(e.from());
            int b = index.get(e.to());
            if (a != b) {
                out.get(a).add(b);
            }
        }
        List<List<Integer>> dag = acyclic(out);

        // Longest-path ranks, in Kahn's order over the DAG.
        int[] indeg = new int[n];
        List<List<Integer>> preds = lists(n);
        for (int a = 0; a < n; a++) {
            for (int b : dag.get(a)) {
                indeg[b]++;
                preds.get(b).add(a);
            }
        }
        Deque<Integer> queue = new ArrayDeque<>();
        for (int i = 0; i < n; i++) {
            if (indeg[i] == 0) {
                queue.add(i);
            }
        }
        while (!queue.isEmpty()) {
            int a = queue.poll();
            for (int b : dag.get(a)) {
                rank[b] = Math.max(rank[b], rank[a] + 1);
                if (--indeg[b] == 0) {
                    queue.add(b);
                }
            }
        }
        int maxRank = Arrays.stream(rank).max().orElse(0);
        List<List<Integer>> ranks = lists(maxRank + 1);
        for (int i = 0; i < n; i++) {
            ranks.get(rank[i]).add(i);
        }

        // Barycenter ordering: a few sweeps down and up.
        double[] pos = new double[n];
        positions(ranks, pos);
        for (int sweep = 0; sweep < 4; sweep++) {
            for (int r = 1; r <= maxRank; r++) {
                orderBy(ranks.get(r), preds, pos);
                positions(ranks, pos);
            }
            for (int r = maxRank - 1; r >= 0; r--) {
                orderBy(ranks.get(r), dag, pos);
                positions(ranks, pos);
            }
        }

        // Coordinates: "cross" runs along a rank, "depth" from rank to rank.
        double[] cross = new double[n];
        double[] crossSize = new double[n];
        double[] depthSize = new double[n];
        for (int i = 0; i < n; i++) {
            double[] s = size(nodes.get(i));
            crossSize[i] = horizontal ? s[1] : s[0];
            depthSize[i] = horizontal ? s[0] : s[1];
        }
        double gap = horizontal ? 18 : 26;
        double rankGap = horizontal ? 64 : 50;
        for (int r = 0; r <= maxRank; r++) {
            double end = Double.NEGATIVE_INFINITY;
            for (int v : ranks.get(r)) {
                double desired = Double.NaN;
                if (r > 0 && !preds.get(v).isEmpty()) {
                    double sum = 0;
                    for (int u : preds.get(v)) {
                        sum += cross[u] + crossSize[u] / 2;
                    }
                    desired = sum / preds.get(v).size() - crossSize[v] / 2;
                }
                double start = end == Double.NEGATIVE_INFINITY ? 0 : end + gap;
                cross[v] = Double.isNaN(desired) ? start : Math.max(desired, start);
                end = cross[v] + crossSize[v];
            }
        }
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            min = Math.min(min, cross[i]);
            max = Math.max(max, cross[i] + crossSize[i]);
        }
        double[] rankStart = new double[maxRank + 1];
        double[] rankDepth = new double[maxRank + 1];
        for (int i = 0; i < n; i++) {
            rankDepth[rank[i]] = Math.max(rankDepth[rank[i]], depthSize[i]);
        }
        double depth = 0;
        for (int r = 0; r <= maxRank; r++) {
            rankStart[r] = depth;
            depth += rankDepth[r] + (r < maxRank ? rankGap : 0);
        }
        boolean reversed = chart.direction() == Flowchart.Direction.BT
                || chart.direction() == Flowchart.Direction.RL;
        for (int i = 0; i < n; i++) {
            double c = cross[i] - min + MARGIN;
            double d = rankStart[rank[i]] + (rankDepth[rank[i]] - depthSize[i]) / 2;
            if (reversed) {
                d = depth - d - depthSize[i];
            }
            d += MARGIN;
            boxes[i] = horizontal ? new Rectangle2D.Double(d, c, depthSize[i], crossSize[i])
                    : new Rectangle2D.Double(c, d, crossSize[i], depthSize[i]);
        }
        double crossExtent = max - min + 2 * MARGIN;
        double depthExtent = depth + 2 * MARGIN;
        width = horizontal ? depthExtent : crossExtent;
        height = horizontal ? crossExtent : depthExtent;
        for (Flowchart.Edge e : chart.edges()) {
            if (e.from().equals(e.to())) {
                width = Math.max(width, boxes[index.get(e.from())].getMaxX() + 40);
            }
        }
        // Curved edges bow out sideways; leave room for them at the edges.
        width += 12;
        height += 12;
    }

    /** The graph with each DFS back edge reversed, so it has no cycles. */
    private static List<List<Integer>> acyclic(List<List<Integer>> out) {
        int n = out.size();
        List<List<Integer>> dag = lists(n);
        int[] state = new int[n]; // 0 unseen, 1 on the stack, 2 finished
        for (int root = 0; root < n; root++) {
            if (state[root] != 0) {
                continue;
            }
            Deque<int[]> stack = new ArrayDeque<>();
            stack.push(new int[] { root, 0 });
            state[root] = 1;
            while (!stack.isEmpty()) {
                int[] top = stack.peek();
                List<Integer> succ = out.get(top[0]);
                if (top[1] < succ.size()) {
                    int v = succ.get(top[1]++);
                    if (state[v] == 1) {
                        dag.get(v).add(top[0]);
                    } else {
                        dag.get(top[0]).add(v);
                        if (state[v] == 0) {
                            state[v] = 1;
                            stack.push(new int[] { v, 0 });
                        }
                    }
                } else {
                    state[top[0]] = 2;
                    stack.pop();
                }
            }
        }
        return dag;
    }

    private static List<List<Integer>> lists(int n) {
        List<List<Integer>> l = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            l.add(new ArrayList<>());
        }
        return l;
    }

    private static void positions(List<List<Integer>> ranks, double[] pos) {
        for (List<Integer> r : ranks) {
            for (int k = 0; k < r.size(); k++) {
                pos[r.get(k)] = (k + 0.5) / r.size();
            }
        }
    }

    private static void orderBy(List<Integer> rank, List<List<Integer>> neighbours, double[] pos) {
        Map<Integer, Double> key = new HashMap<>();
        for (int v : rank) {
            List<Integer> ns = neighbours.get(v);
            key.put(v, ns.isEmpty() ? pos[v] : ns.stream().mapToDouble(u -> pos[u]).average().orElse(pos[v]));
        }
        rank.sort(Comparator.comparingDouble(key::get));
    }

    MermaidRenderer.Diagram paint(double scale) {
        BufferedImage img = MermaidRenderer.image(width, height, scale);
        Graphics2D g = MermaidRenderer.begin(img, scale, p);
        g.setFont(font);
        taken.clear();
        taken.addAll(Arrays.asList(boxes));
        Set<String> pairs = new HashSet<>();
        for (Flowchart.Edge e : chart.edges()) {
            pairs.add(e.from() + "\u0000" + e.to());
        }
        for (Flowchart.Edge e : chart.edges()) {
            drawEdge(g, e, pairs.contains(e.to() + "\u0000" + e.from()));
        }
        for (int i = 0; i < nodes.size(); i++) {
            drawNode(g, nodes.get(i), boxes[i]);
        }
        g.dispose();
        return new MermaidRenderer.Diagram(img, (int) Math.ceil(width), (int) Math.ceil(height));
    }

    private void drawEdge(Graphics2D g, Flowchart.Edge e, boolean hasReverse) {
        int a = index.get(e.from());
        int b = index.get(e.to());
        g.setColor(p.line());
        g.setStroke(switch (e.line()) {
            case DOTTED -> MermaidRenderer.dashed(1.3f, 4f, 4f);
            case THICK -> MermaidRenderer.solid(2.8f);
            default -> MermaidRenderer.solid(1.3f);
        });
        Rectangle2D ra = boxes[a];
        Rectangle2D rb = boxes[b];
        if (a == b) {
            double x = ra.getMaxX();
            double y = ra.getCenterY();
            Path2D loop = new Path2D.Double();
            loop.moveTo(x, y - 6);
            loop.curveTo(x + 30, y - 22, x + 30, y + 22, x + 2, y + 6);
            g.draw(loop);
            if (e.arrow()) {
                MermaidRenderer.arrowHead(g, new Point2D.Double(x + 14, y + 14), new Point2D.Double(x + 1, y + 6), 8);
            }
            if (e.label() != null) {
                placeLabel(g, e.label(), x + 24, y);
            }
            return;
        }
        Point2D ca = new Point2D.Double(ra.getCenterX(), ra.getCenterY());
        Point2D cb = new Point2D.Double(rb.getCenterX(), rb.getCenterY());
        boolean curved = hasReverse || rank[a] >= rank[b] || rank[b] - rank[a] > 1;
        Point2D control = null;
        if (curved) {
            double dx = cb.getX() - ca.getX();
            double dy = cb.getY() - ca.getY();
            double len = Math.max(1, Math.hypot(dx, dy));
            boolean adjacent = Math.abs(rank[a] - rank[b]) == 1;
            double bend = hasReverse && adjacent ? 12 : Math.min(60, 22 + len * 0.12);
            control = new Point2D.Double((ca.getX() + cb.getX()) / 2 - dy / len * bend,
                    (ca.getY() + cb.getY()) / 2 + dx / len * bend);
        }
        Point2D start = clip(ra, nodes.get(a).shape(), control != null ? control : cb);
        Point2D end = clip(rb, nodes.get(b).shape(), control != null ? control : ca);
        Point2D mid;
        if (control != null) {
            g.draw(new QuadCurve2D.Double(start.getX(), start.getY(), control.getX(), control.getY(), end.getX(),
                    end.getY()));
            mid = new Point2D.Double(0.25 * start.getX() + 0.5 * control.getX() + 0.25 * end.getX(),
                    0.25 * start.getY() + 0.5 * control.getY() + 0.25 * end.getY());
        } else {
            g.draw(new Line2D.Double(start, end));
            mid = new Point2D.Double((start.getX() + end.getX()) / 2, (start.getY() + end.getY()) / 2);
        }
        if (e.arrow()) {
            g.setStroke(new BasicStroke(1f));
            MermaidRenderer.arrowHead(g, control != null ? control : start, end,
                    e.line() == Flowchart.Line.THICK ? 11 : 9);
        }
        if (e.label() != null) {
            placeLabel(g, e.label(), mid.getX(), mid.getY());
        }
    }

    /** Draws an edge label at (cx, cy), or nudged along the edge's cross
     *  axis to the nearest spot clear of other labels and of nodes. */
    private void placeLabel(Graphics2D g, String text, double cx, double cy) {
        double w = MermaidRenderer.textWidth(fm, text) + 8;
        double h = MermaidRenderer.textHeight(fm, text) + 2;
        boolean horizontal = chart.direction() == Flowchart.Direction.LR
                || chart.direction() == Flowchart.Direction.RL;
        double step = horizontal ? h * 0.6 : w * 0.4;
        Rectangle2D best = null;
        for (int k = 0; k <= 8 && best == null; k++) {
            double offset = (k % 2 == 0 ? 1 : -1) * ((k + 1) / 2) * step;
            double x = cx + (horizontal ? 0 : offset);
            double y = cy + (horizontal ? offset : 0);
            Rectangle2D r = new Rectangle2D.Double(x - w / 2, y - h / 2, w, h);
            if (taken.stream().noneMatch(r::intersects)) {
                best = r;
            }
        }
        if (best == null) {
            best = new Rectangle2D.Double(cx - w / 2, cy - h / 2, w, h);
        }
        taken.add(best);
        MermaidRenderer.label(g, fm, text, best.getCenterX(), best.getCenterY(), p);
    }

    /** Where the line from the box's center toward {@code toward} leaves
     *  the node's outline. */
    static Point2D clip(Rectangle2D box, Flowchart.Shape shape, Point2D toward) {
        double cx = box.getCenterX();
        double cy = box.getCenterY();
        double dx = toward.getX() - cx;
        double dy = toward.getY() - cy;
        if (dx == 0 && dy == 0) {
            return new Point2D.Double(cx, cy);
        }
        double a = box.getWidth() / 2;
        double b = box.getHeight() / 2;
        double t = switch (shape) {
            case CIRCLE -> 1 / Math.sqrt((dx / a) * (dx / a) + (dy / b) * (dy / b));
            case DIAMOND -> 1 / (Math.abs(dx) / a + Math.abs(dy) / b);
            default -> Math.min(dx == 0 ? Double.MAX_VALUE : a / Math.abs(dx),
                    dy == 0 ? Double.MAX_VALUE : b / Math.abs(dy));
        };
        t = Math.min(t, 1);
        return new Point2D.Double(cx + dx * t, cy + dy * t);
    }

    private void drawNode(Graphics2D g, Flowchart.Node node, Rectangle2D r) {
        double x = r.getX();
        double y = r.getY();
        double w = r.getWidth();
        double h = r.getHeight();
        Shape outline = switch (node.shape()) {
            case ROUND -> new RoundRectangle2D.Double(x, y, w, h, 14, 14);
            case STADIUM -> new RoundRectangle2D.Double(x, y, w, h, h, h);
            case CIRCLE -> new Ellipse2D.Double(x, y, w, h);
            case DIAMOND -> polygon(x + w / 2, y, x + w, y + h / 2, x + w / 2, y + h, x, y + h / 2);
            case HEXAGON -> polygon(x + h / 2, y, x + w - h / 2, y, x + w, y + h / 2, x + w - h / 2, y + h,
                    x + h / 2, y + h, x, y + h / 2);
            case PARALLELOGRAM -> polygon(x + 10, y, x + w, y, x + w - 10, y + h, x, y + h);
            case ASYMMETRIC -> polygon(x, y, x + w, y, x + w, y + h, x, y + h, x + 12, y + h / 2);
            default -> new Rectangle2D.Double(x, y, w, h);
        };
        g.setColor(p.nodeFill());
        g.fill(outline);
        g.setColor(p.nodeStroke());
        g.setStroke(new BasicStroke(1.3f));
        g.draw(outline);
        if (node.shape() == Flowchart.Shape.SUBROUTINE) {
            g.draw(new Line2D.Double(x + 8, y, x + 8, y + h));
            g.draw(new Line2D.Double(x + w - 8, y, x + w - 8, y + h));
        } else if (node.shape() == Flowchart.Shape.CYLINDER) {
            g.setColor(p.nodeFill());
            g.fill(new Ellipse2D.Double(x, y, w, 12));
            g.setColor(p.nodeStroke());
            g.draw(new Ellipse2D.Double(x, y, w, 12));
        }
        g.setColor(p.text());
        MermaidRenderer.drawText(g, fm, node.label(), r.getCenterX(),
                r.getCenterY() + (node.shape() == Flowchart.Shape.CYLINDER ? 4 : 0));
    }

    private static Path2D polygon(double... xy) {
        Path2D path = new Path2D.Double();
        path.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) {
            path.lineTo(xy[i], xy[i + 1]);
        }
        path.closePath();
        return path;
    }
}
