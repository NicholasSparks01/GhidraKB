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

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Places a graph's nodes: related ones attract, all of them repel, and a
 * light pull to the middle keeps unconnected groups together. Pure, and
 * deterministic -- the same graph always gets the same picture.
 *
 * Repulsion between far-apart nodes is approximated with a quadtree
 * (Barnes-Hut), so thousands of nodes take a second or so, not minutes.
 */
public final class ForceLayout {

    /** The distance a single relationship settles at, roughly. */
    private static final double SPACING = 90;
    /** How coarse the far-field approximation is: 0 is exact. */
    private static final double THETA = 0.9;
    /** The pull to the middle. */
    private static final double GRAVITY = 0.4;

    private ForceLayout() {
    }

    /**
     * @param start positions from an earlier layout (may be empty): nodes
     *        in it stay close to where they were, new ones start beside a
     *        neighbour, so a small change doesn't reshuffle the picture
     * @param cancelled polled between steps
     */
    public static Map<String, Point2D> layout(KnowledgeGraph graph, Map<String, Point2D> start,
            BooleanSupplier cancelled) {
        List<GraphNode> nodes = new ArrayList<>(graph.nodes());
        int n = nodes.size();
        double[] x = new double[n];
        double[] y = new double[n];
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < n; i++) {
            index.put(nodes.get(i).id(), i);
        }
        int known = seed(graph, nodes, start, x, y);

        int m = graph.edges().size();
        int[] from = new int[m];
        int[] to = new int[m];
        double[] degree = new double[n];
        for (int e = 0; e < m; e++) {
            from[e] = index.get(graph.edges().get(e).from());
            to[e] = index.get(graph.edges().get(e).to());
            degree[from[e]]++;
            degree[to[e]]++;
        }

        // Mostly known already: a short, gentle settle rather than a full run.
        boolean warm = n > 0 && known >= n * 0.7;
        int steps = warm ? 60 : n > 3000 ? 160 : n > 800 ? 260 : 400;
        double heat = warm ? SPACING * 0.35 : SPACING * 2.5;
        double[] fx = new double[n];
        double[] fy = new double[n];
        for (int step = 0; step < steps && !cancelled.getAsBoolean(); step++) {
            Arrays.fill(fx, 0);
            Arrays.fill(fy, 0);
            Quad tree = Quad.of(x, y);
            for (int i = 0; i < n; i++) {
                tree.repel(i, x, y, fx, fy);
                // Nothing else holds an unconnected node near the rest.
                double gravity = degree[i] == 0 ? 3 * GRAVITY : GRAVITY;
                fx[i] -= x[i] * gravity;
                fy[i] -= y[i] * gravity;
            }
            for (int e = 0; e < m; e++) {
                int a = from[e];
                int b = to[e];
                double dx = x[b] - x[a];
                double dy = y[b] - y[a];
                double d = Math.max(1, Math.hypot(dx, dy));
                // A hub's many links each pull less, or everything it
                // touches would collapse onto it.
                double pull = d / SPACING / Math.sqrt(Math.max(1, Math.min(degree[a], degree[b])));
                fx[a] += dx * pull;
                fy[a] += dy * pull;
                fx[b] -= dx * pull;
                fy[b] -= dy * pull;
            }
            double limit = Math.max(0.5, heat * (1 - (double) step / steps));
            for (int i = 0; i < n; i++) {
                double f = Math.hypot(fx[i], fy[i]);
                if (f > 1e-9) {
                    double move = Math.min(limit, f * 0.5);
                    x[i] += fx[i] / f * move;
                    y[i] += fy[i] / f * move;
                }
            }
        }
        Map<String, Point2D> result = new HashMap<>();
        for (int i = 0; i < n; i++) {
            result.put(nodes.get(i).id(), new Point2D.Double(x[i], y[i]));
        }
        return result;
    }

    /** Starting positions; returns how many came from {@code start}. */
    private static int seed(KnowledgeGraph graph, List<GraphNode> nodes, Map<String, Point2D> start,
            double[] x, double[] y) {
        int known = 0;
        for (int i = 0; i < nodes.size(); i++) {
            String id = nodes.get(i).id();
            Point2D p = start.get(id);
            // A sunflower spiral: evenly spread, never two at one point.
            double angle = i * 2.399963;
            double radius = SPACING * 0.6 * Math.sqrt(i + 0.5);
            if (p != null) {
                known++;
                x[i] = p.getX();
                y[i] = p.getY();
                continue;
            }
            Point2D near = null;
            for (String nb : graph.neighbors(id)) {
                near = start.get(nb);
                if (near != null) {
                    break;
                }
            }
            if (near != null) {
                x[i] = near.getX() + Math.cos(angle) * SPACING * 0.7;
                y[i] = near.getY() + Math.sin(angle) * SPACING * 0.7;
            } else {
                x[i] = Math.cos(angle) * radius;
                y[i] = Math.sin(angle) * radius;
            }
        }
        return known;
    }

    /** A square of the plane: its nodes' count and centre, and its four
     *  quarters if it holds more than one. */
    private static final class Quad {
        private static final double STRENGTH = SPACING * SPACING;

        private final double cx;
        private final double cy;
        private final double half;
        private double sumX;
        private double sumY;
        private int count;
        private int only = -1;
        private Quad[] quarters;

        private Quad(double cx, double cy, double half) {
            this.cx = cx;
            this.cy = cy;
            this.half = half;
        }

        static Quad of(double[] x, double[] y) {
            double reach = 1;
            for (int i = 0; i < x.length; i++) {
                reach = Math.max(reach, Math.max(Math.abs(x[i]), Math.abs(y[i])));
            }
            Quad root = new Quad(0, 0, reach + 1);
            for (int i = 0; i < x.length; i++) {
                root.add(i, x, y, 0);
            }
            return root;
        }

        private void add(int i, double[] x, double[] y, int depth) {
            count++;
            sumX += x[i];
            sumY += y[i];
            if (count == 1) {
                only = i;
                return;
            }
            if (depth > 40) {
                return; // nodes at (nearly) one point: treated as a clump
            }
            if (quarters == null) {
                quarters = new Quad[4];
                int first = only;
                only = -1;
                quarter(first, x, y).add(first, x, y, depth + 1);
            }
            quarter(i, x, y).add(i, x, y, depth + 1);
        }

        private Quad quarter(int i, double[] x, double[] y) {
            int q = (x[i] >= cx ? 1 : 0) + (y[i] >= cy ? 2 : 0);
            if (quarters[q] == null) {
                double h = half / 2;
                quarters[q] = new Quad(cx + ((q & 1) != 0 ? h : -h), cy + ((q & 2) != 0 ? h : -h), h);
            }
            return quarters[q];
        }

        void repel(int i, double[] x, double[] y, double[] fx, double[] fy) {
            if (only == i) {
                return;
            }
            double dx = x[i] - sumX / count;
            double dy = y[i] - sumY / count;
            double d2 = dx * dx + dy * dy;
            if (quarters == null || 4 * half * half < THETA * THETA * d2) {
                if (d2 < 0.01) { // on top of each other: push apart, each its own way
                    dx = Math.cos(i * 2.4);
                    dy = Math.sin(i * 2.4);
                    d2 = 1;
                }
                double f = STRENGTH * count / Math.max(d2, 25);
                fx[i] += dx * f;
                fy[i] += dy * f;
                return;
            }
            for (Quad q : quarters) {
                if (q != null) {
                    q.repel(i, x, y, fx, fy);
                }
            }
        }
    }
}
