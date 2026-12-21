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

import kb.graph.GraphNode;
import kb.subsystem.MapLayout;
import kb.subsystem.Subsystem.Member;
import kb.subsystem.Subsystem.MemberKind;
import kb.subsystem.Subsystem.Position;
import kb.subsystem.SubsystemAnalysis;
import kb.subsystem.SubsystemAnalysis.Group;
import kb.subsystem.SubsystemAnalysis.Item;
import kb.subsystem.SubsystemAnalysis.Link;
import kb.ui.KbTheme;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Shape;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.QuadCurve2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Draws the Subsystem Map: a box per subsystem listing its members, and an
 * arrow from each subsystem to the ones it depends on, wider the more it
 * does. Boxes can be dragged into place, and members dragged from one box
 * to another.
 */
public class SubsystemMapView extends GraphCanvas {

    /** What's selected, pointed at, or clicked: a subsystem, one member of
     *  it, or the link between two. */
    public sealed interface Target {
    }

    public record BoxTarget(String id) implements Target {
    }

    public record MemberTarget(String id, Member member) implements Target {
    }

    public record LinkTarget(String fromId, String toId) implements Target {
    }

    /** The "12 more" line that opens a box up. */
    private record MoreTarget(String id) implements Target {
    }

    public interface Listener {
        /** Something was clicked; null for the background. */
        void selected(Target target);

        void opened(Target target);

        /** Right-click; null for the background. */
        void menu(Target target, Point at);

        /** A box was dragged: where every box now is. */
        void arranged(Map<String, Position> positions);

        void memberMoved(String fromId, String toId, Member member);
    }

    private static final double WIDTH = 220;
    private static final double HEADER = 52;
    // Even, like the others: box heights then halve exactly, so a box that is
    // stored and placed again never creeps.
    private static final double ROW = 20;
    private static final double BOTTOM = 8;
    private static final int ROWS_SHOWN = 8;
    /** How far to bend an arrow to get past a box: the least that works. */
    private static final int[] BENDS = { 0, 60, -60, 130, -130, 220, -220, 330, -330, 460, -460 };
    private static final double[] LABELS = { 0.5, 0.42, 0.58, 0.34, 0.66, 0.26, 0.74, 0.18, 0.82 };
    /** Nearer its start, so the labels of a pair aren't side by side. */
    private static final double[] PAIR_LABELS = { 0.38, 0.3, 0.46, 0.22, 0.54, 0.62, 0.7 };

    private final Listener listener;
    private SubsystemAnalysis map = SubsystemAnalysis.EMPTY;
    private Map<String, Rectangle2D> boxes = new LinkedHashMap<>();
    private final Map<LinkTarget, QuadCurve2D> curves = new HashMap<>();
    private final Set<String> opened = new HashSet<>();
    private Target selected;
    private MemberTarget draggedMember;
    private Point2D memberAt;
    private String dropOn;

    public SubsystemMapView(Listener listener) {
        this.listener = listener;
    }

    /** @param fit whether to arrange boxes nobody has placed from scratch,
     *        and bring everything into view */
    public void show(SubsystemAnalysis newMap, boolean fit) {
        setMessage(null);
        map = newMap;
        place(fit);
        if (selected != null && !exists(selected)) {
            selected = null;
        }
        if (fit) {
            fit();
        }
        repaint();
    }

    public void showMessage(String text) {
        map = SubsystemAnalysis.EMPTY;
        boxes = new LinkedHashMap<>();
        selected = null;
        setMessage(text);
    }

    public Target selected() {
        return selected;
    }

    public void select(Target target, boolean center) {
        selected = target != null && exists(target) ? target : null;
        if (center && selected instanceof BoxTarget b) {
            Rectangle2D r = boxes.get(b.id());
            centerOn(r.getCenterX(), r.getCenterY());
        }
        repaint();
    }

    private boolean exists(Target t) {
        return switch (t) {
            case BoxTarget b -> map.group(b.id()) != null;
            case MoreTarget m -> map.group(m.id()) != null;
            case MemberTarget m -> map.group(m.id()) != null && map.group(m.id()).subsystem().has(m.member());
            case LinkTarget l -> link(l) != null;
        };
    }

    private Link link(LinkTarget t) {
        for (Link l : map.links()) {
            if (l.fromId().equals(t.fromId()) && l.toId().equals(t.toId())) {
                return l;
            }
        }
        return null;
    }

    // ---- placing ----

    private void place(boolean startOver) {
        List<MapLayout.Box> toPlace = new ArrayList<>();
        for (Group g : map.groups()) {
            String id = g.subsystem().id();
            Position top = g.subsystem().position();
            if (top == null && !startOver && boxes.containsKey(id)) {
                top = top(boxes.get(id)); // automatic, but no reason to move it now
            }
            double height = height(g);
            toPlace.add(new MapLayout.Box(id, WIDTH, height,
                    top == null ? null : new Position(top.x(), (int) Math.round(top.y() + height / 2))));
        }
        List<MapLayout.Tie> ties = map.links().stream().map(l -> new MapLayout.Tie(l.fromId(), l.toId())).toList();
        boxes = MapLayout.place(toPlace, ties);
        curves.clear();
    }

    private int rows(Group g) {
        int n = g.items().size();
        // Never "1 more" on a line that could have been that one.
        return opened.contains(g.subsystem().id()) || n <= ROWS_SHOWN + 1 ? n : ROWS_SHOWN;
    }

    private boolean hasMore(Group g) {
        return g.items().size() > ROWS_SHOWN + 1;
    }

    private double height(Group g) {
        int lines = g.items().isEmpty() ? 1 : rows(g) + (hasMore(g) ? 1 : 0);
        return HEADER + lines * ROW + BOTTOM;
    }

    private Map<String, Position> tops() {
        Map<String, Position> result = new LinkedHashMap<>();
        boxes.forEach((id, r) -> result.put(id, top(r)));
        return result;
    }

    private static Position top(Rectangle2D r) {
        return new Position((int) Math.round(r.getCenterX()), (int) Math.round(r.getY()));
    }

    // ---- drawing ----

    @Override
    Rectangle2D worldBounds() {
        Rectangle2D all = null;
        for (Rectangle2D r : boxes.values()) {
            all = all == null ? (Rectangle2D) r.clone() : all.createUnion(r);
        }
        return all;
    }

    /** What to pick out: what's pointed at, else what's selected. */
    private Target focus() {
        Target t = hover() instanceof Target h && exists(h) ? h : selected;
        return t instanceof MemberTarget m ? new BoxTarget(m.id()) : t instanceof MoreTarget m ? new BoxTarget(m.id())
                : t;
    }

    private static boolean related(Link l, Target focus) {
        return focus == null || switch (focus) {
            case BoxTarget b -> l.fromId().equals(b.id()) || l.toId().equals(b.id());
            case LinkTarget t -> l.fromId().equals(t.fromId()) && l.toId().equals(t.toId());
            default -> true;
        };
    }

    @Override
    void paintWorld(Graphics2D g) {
        Target focus = focus();
        for (Link l : map.links()) {
            if (!related(l, focus)) {
                paintLink(g, l, true, false);
            }
        }
        for (Link l : map.links()) {
            if (related(l, focus)) {
                paintLink(g, l, false, focus != null);
            }
        }
        for (Group group : map.groups()) {
            paintBox(g, group);
        }
        for (Link l : map.links()) {
            paintLinkLabel(g, l, !related(l, focus), focus != null && related(l, focus));
        }
        if (memberAt != null && draggedMember != null) {
            paintDragged(g, draggedMember);
        }
    }

    private void paintBox(Graphics2D g, Group group) {
        String id = group.subsystem().id();
        Rectangle2D r = boxes.get(id);
        int color = group.subsystem().color();
        Color strong = GraphColors.subsystem(color);
        boolean on = selected instanceof BoxTarget b && b.id().equals(id) || id.equals(dropOn);
        Shape outline = new RoundRectangle2D.Double(r.getX(), r.getY(), r.getWidth(), r.getHeight(), 12, 12);
        g.setColor(KbTheme.background());
        g.fill(outline);
        g.setColor(GraphColors.subsystemFill(color));
        g.fill(outline);
        g.setColor(strong);
        g.setStroke(new BasicStroke(on ? 3f : 1.4f));
        g.draw(outline);

        Font base = KbTheme.uiFont().deriveFont(12f);
        double x = r.getX() + 12;
        double y = r.getY();
        double inner = r.getWidth() - 24;
        g.setFont(base.deriveFont(Font.BOLD, 14f));
        g.setColor(KbTheme.foreground());
        String name = group.subsystem().name().isBlank() ? "(unnamed)" : group.subsystem().name();
        g.drawString(clip(g.getFontMetrics(), name, inner), (float) x, (float) y + 21);
        g.setFont(base.deriveFont(11f));
        g.setColor(KbTheme.muted());
        g.drawString(clip(g.getFontMetrics(), SubsystemDetails.counts(group), inner), (float) x, (float) y + 37);

        // How much of it has pages.
        double barY = y + 43;
        g.setColor(KbTheme.blend(GraphColors.subsystemFill(color), strong, 0.25));
        g.fill(new RoundRectangle2D.Double(x, barY, inner, 3, 3, 3));
        if (!group.items().isEmpty() && group.documented() > 0) {
            g.setColor(strong);
            g.fill(new RoundRectangle2D.Double(x, barY,
                    Math.max(3, inner * group.documented() / group.items().size()), 3, 3, 3));
        }

        g.setFont(base);
        FontMetrics fm = g.getFontMetrics();
        if (group.items().isEmpty()) {
            g.setColor(KbTheme.muted());
            g.drawString("Nothing in it yet", (float) x, (float) (y + HEADER + 14));
            return;
        }
        int rows = rows(group);
        for (int i = 0; i < rows; i++) {
            Item item = group.items().get(i);
            double rowY = y + HEADER + i * ROW;
            Target row = new MemberTarget(id, item.member());
            if (row.equals(hover()) || row.equals(selected)) {
                g.setColor(KbTheme.blend(GraphColors.subsystemFill(color), strong, 0.22));
                g.fill(new RoundRectangle2D.Double(x - 6, rowY, inner + 12, ROW, 6, 6));
            }
            GraphNode.Kind kind = item.member().kind() == MemberKind.FUNCTION ? GraphNode.Kind.FUNCTION
                    : GraphNode.Kind.DATATYPE;
            Shape mark = NodeShapes.of(kind, x + 5, rowY + ROW / 2, 4);
            g.setColor(item.missing() ? KbTheme.error() : GraphColors.node(kind));
            g.setStroke(new BasicStroke(1.3f));
            if (item.documented()) {
                g.fill(mark);
            }
            g.draw(mark);
            g.setColor(item.missing() ? KbTheme.error() : KbTheme.foreground());
            g.drawString(clip(fm, item.name(), inner - 18), (float) x + 16,
                    (float) (rowY + (ROW - fm.getHeight()) / 2 + fm.getAscent()));
        }
        if (hasMore(group)) {
            double rowY = y + HEADER + rows * ROW;
            g.setColor(new MoreTarget(id).equals(hover()) ? KbTheme.accent() : KbTheme.muted());
            g.drawString(opened.contains(id) ? "Show fewer" : group.items().size() - rows + " more\u2026",
                    (float) x + 16, (float) (rowY + (ROW - fm.getHeight()) / 2 + fm.getAscent()));
        }
    }

    private void paintDragged(Graphics2D g, MemberTarget m) {
        g.setFont(KbTheme.uiFont().deriveFont(12f));
        FontMetrics fm = g.getFontMetrics();
        int w = fm.stringWidth(m.member().name()) + 16;
        Shape chip = new RoundRectangle2D.Double(memberAt.getX() + 10, memberAt.getY() + 6, w, 22, 11, 11);
        g.setColor(KbTheme.background());
        g.fill(chip);
        g.setColor(KbTheme.accent());
        g.setStroke(new BasicStroke(1.3f));
        g.draw(chip);
        g.setColor(KbTheme.foreground());
        g.drawString(m.member().name(), (float) memberAt.getX() + 18, (float) memberAt.getY() + 21);
    }

    private boolean goesBothWays(Link l) {
        return link(new LinkTarget(l.toId(), l.fromId())) != null;
    }

    /** The arrow for a link, from border to border: straight, or bent
     *  around the boxes in between if that gets past them. */
    private QuadCurve2D curve(Link l) {
        return curves.computeIfAbsent(new LinkTarget(l.fromId(), l.toId()), k -> route(l));
    }

    private QuadCurve2D route(Link l) {
        Rectangle2D a = boxes.get(l.fromId());
        Rectangle2D b = boxes.get(l.toId());
        double dx = b.getCenterX() - a.getCenterX();
        double dy = b.getCenterY() - a.getCenterY();
        double d = Math.max(1, Math.hypot(dx, dy));
        // A pair of opposite links run side by side.
        double side = goesBothWays(l) ? 16 : 0;
        QuadCurve2D straight = null;
        for (int bend : BENDS) {
            double middleX = (a.getCenterX() + b.getCenterX()) / 2 - dy / d * (side + bend);
            double middleY = (a.getCenterY() + b.getCenterY()) / 2 + dx / d * (side + bend);
            Point2D from = new Point2D.Double(a.getCenterX() - dy / d * side, a.getCenterY() + dx / d * side);
            Point2D to = new Point2D.Double(b.getCenterX() - dy / d * side, b.getCenterY() + dx / d * side);
            Point2D middle = new Point2D.Double(middleX, middleY);
            QuadCurve2D c = new QuadCurve2D.Double();
            c.setCurve(border(a, from, middle, 0), middle, border(b, to, middle, 5));
            if (bend == 0) {
                straight = c;
            }
            if (isClear(c, l)) {
                return c;
            }
        }
        return straight;
    }

    private boolean isClear(QuadCurve2D c, Link l) {
        for (Map.Entry<String, Rectangle2D> e : boxes.entrySet()) {
            if (e.getKey().equals(l.fromId()) || e.getKey().equals(l.toId())) {
                continue;
            }
            Rectangle2D r = e.getValue();
            Rectangle2D room = new Rectangle2D.Double(r.getX() - 8, r.getY() - 8, r.getWidth() + 16, r.getHeight() + 16);
            for (int i = 0; i <= 24; i++) {
                if (room.contains(at(c, i / 24.0))) {
                    return false;
                }
            }
        }
        return true;
    }

    private static Point2D at(QuadCurve2D c, double t) {
        double u = 1 - t;
        return new Point2D.Double(u * u * c.getX1() + 2 * u * t * c.getCtrlX() + t * t * c.getX2(),
                u * u * c.getY1() + 2 * u * t * c.getCtrlY() + t * t * c.getY2());
    }

    /** Where the line from {@code inside} to {@code outside} leaves the box. */
    private static Point2D border(Rectangle2D box, Point2D inside, Point2D outside, double beyond) {
        double dx = outside.getX() - inside.getX();
        double dy = outside.getY() - inside.getY();
        double tx = dx == 0 ? Double.MAX_VALUE
                : ((dx > 0 ? box.getMaxX() : box.getX()) - inside.getX()) / dx;
        double ty = dy == 0 ? Double.MAX_VALUE
                : ((dy > 0 ? box.getMaxY() : box.getY()) - inside.getY()) / dy;
        double t = Math.min(1, Math.min(tx, ty));
        double d = Math.max(1, Math.hypot(dx, dy));
        return new Point2D.Double(inside.getX() + dx * t + dx / d * beyond, inside.getY() + dy * t + dy / d * beyond);
    }

    private static double width(Link l) {
        return 1.4 + Math.min(4.5, Math.log(l.uses().size()) / Math.log(2) * 0.8);
    }

    private static Color linkColor(boolean faded, boolean strong) {
        Color c = KbTheme.blend(GraphColors.edge(), KbTheme.foreground(), strong ? 0.5 : 0.2);
        return faded ? KbTheme.blend(c, KbTheme.background(), 0.75) : c;
    }

    private void paintLink(Graphics2D g, Link l, boolean faded, boolean strong) {
        QuadCurve2D c = curve(l);
        g.setColor(linkColor(faded, strong));
        double w = width(l);
        double dx = c.getX2() - c.getCtrlX();
        double dy = c.getY2() - c.getCtrlY();
        double d = Math.max(1, Math.hypot(dx, dy));
        double ux = dx / d;
        double uy = dy / d;
        double size = 8 + w;
        g.setStroke(new BasicStroke((float) w, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
        g.draw(new QuadCurve2D.Double(c.getX1(), c.getY1(), c.getCtrlX(), c.getCtrlY(),
                c.getX2() - ux * size * 0.8, c.getY2() - uy * size * 0.8));
        Path2D head = new Path2D.Double();
        head.moveTo(c.getX2(), c.getY2());
        head.lineTo(c.getX2() - ux * size - uy * size * 0.5, c.getY2() - uy * size + ux * size * 0.5);
        head.lineTo(c.getX2() - ux * size + uy * size * 0.5, c.getY2() - uy * size - ux * size * 0.5);
        head.closePath();
        g.fill(head);
    }

    /** Where a link's label goes: the middle of it, or the nearest place
     *  along it that isn't on a box; null if there's none. */
    private Rectangle2D labelBox(Link l, FontMetrics fm) {
        double w = fm.stringWidth(SubsystemDetails.counts(l)) + 12;
        for (double t : goesBothWays(l) ? PAIR_LABELS : LABELS) {
            Point2D p = at(curve(l), t);
            Rectangle2D r = new Rectangle2D.Double(p.getX() - w / 2, p.getY() - 9, w, 18);
            if (boxes.values().stream().noneMatch(r::intersects)) {
                return r;
            }
        }
        return null;
    }

    private static Font labelFont() {
        return KbTheme.uiFont().deriveFont(11f);
    }

    private void paintLinkLabel(Graphics2D g, Link l, boolean faded, boolean strong) {
        g.setFont(labelFont());
        FontMetrics fm = g.getFontMetrics();
        Rectangle2D r = faded ? null : labelBox(l, fm);
        if (r == null) {
            return;
        }
        Shape pill = new RoundRectangle2D.Double(r.getX(), r.getY(), r.getWidth(), r.getHeight(), 18, 18);
        g.setColor(KbTheme.background());
        g.fill(pill);
        g.setStroke(new BasicStroke(1f));
        g.setColor(linkColor(false, strong));
        g.draw(pill);
        g.setColor(strong ? KbTheme.foreground() : KbTheme.muted());
        g.drawString(SubsystemDetails.counts(l), (float) r.getX() + 6,
                (float) (r.getY() + (r.getHeight() - fm.getHeight()) / 2 + fm.getAscent()));
    }

    // ---- interaction ----

    @Override
    Object hit(Point2D p) {
        FontMetrics fm = getFontMetrics(labelFont());
        for (Link l : map.links()) {
            Rectangle2D label = labelBox(l, fm);
            if (label != null && label.contains(p)) {
                return new LinkTarget(l.fromId(), l.toId());
            }
        }
        List<Group> groups = map.groups();
        for (int i = groups.size() - 1; i >= 0; i--) {
            Group g = groups.get(i);
            Rectangle2D r = boxes.get(g.subsystem().id());
            if (!r.contains(p)) {
                continue;
            }
            int row = (int) Math.floor((p.getY() - r.getY() - HEADER) / ROW);
            if (p.getY() - r.getY() >= HEADER && row < rows(g)) {
                return new MemberTarget(g.subsystem().id(), g.items().get(row).member());
            }
            if (row == rows(g) && hasMore(g)) {
                return new MoreTarget(g.subsystem().id());
            }
            return new BoxTarget(g.subsystem().id());
        }
        for (Link l : map.links()) {
            for (int i = 0; i < 24; i++) {
                Point2D a = at(curve(l), i / 24.0);
                Point2D b = at(curve(l), (i + 1) / 24.0);
                if (Line2D.ptSegDist(a.getX(), a.getY(), b.getX(), b.getY(), p.getX(), p.getY())
                        <= width(l) / 2 + 4 / scale()) {
                    return new LinkTarget(l.fromId(), l.toId());
                }
            }
        }
        return null;
    }

    @Override
    void clicked(Object on, int count) {
        if (on instanceof MoreTarget more) {
            if (!opened.remove(more.id())) {
                opened.add(more.id());
            }
            // Grow or shrink downwards, from where the box is.
            Rectangle2D r = boxes.get(more.id());
            r.setRect(r.getX(), r.getY(), r.getWidth(), height(map.group(more.id())));
            curves.clear();
            repaint();
            return;
        }
        if (count == 2 && on != null) {
            listener.opened((Target) on);
            return;
        }
        selected = (Target) on;
        repaint();
        listener.selected(selected);
    }

    @Override
    void menuRequested(Object on, Point at) {
        Target t = on instanceof MoreTarget m ? new BoxTarget(m.id()) : (Target) on;
        if (t != null) {
            clicked(t, 1);
        }
        listener.menu(t, at);
    }

    @Override
    boolean canDrag(Object on) {
        return on instanceof BoxTarget || on instanceof MemberTarget;
    }

    @Override
    void dragged(Object on, double dx, double dy, Point2D world) {
        if (on instanceof BoxTarget b) {
            Rectangle2D r = boxes.get(b.id());
            r.setRect(r.getX() + dx, r.getY() + dy, r.getWidth(), r.getHeight());
            curves.clear();
        } else if (on instanceof MemberTarget m) {
            draggedMember = m;
            memberAt = world;
            dropOn = boxAt(world);
            if (m.id().equals(dropOn)) {
                dropOn = null;
            }
        }
    }

    @Override
    void dropped(Object on, Point2D world) {
        String to = dropOn;
        draggedMember = null;
        memberAt = null;
        dropOn = null;
        if (on instanceof BoxTarget) {
            listener.arranged(tops());
        } else if (on instanceof MemberTarget m && to != null) {
            listener.memberMoved(m.id(), to, m.member());
        }
    }

    private String boxAt(Point2D p) {
        for (Map.Entry<String, Rectangle2D> e : boxes.entrySet()) {
            if (e.getValue().contains(p)) {
                return e.getKey();
            }
        }
        return null;
    }

    @Override
    String tooltip(Object on) {
        return switch ((Target) on) {
            case MemberTarget m -> {
                Item item = map.group(m.id()).items().stream().filter(i -> i.member().sameAs(m.member())).findFirst()
                        .orElse(null);
                if (item == null) {
                    yield null;
                }
                String where = item.missing() ? "No longer in the program"
                        : item.address() != null ? "Function at " + item.address() : m.member().target();
                yield "<html><b>" + KbHtml.esc(item.name()) + "</b><br>" + KbHtml.esc(where) + "<br>"
                        + (item.documented() ? "Has a page" : "No page yet") + "</html>";
            }
            case BoxTarget b -> {
                String text = map.group(b.id()).subsystem().description();
                yield text.isBlank() ? null : "<html>" + KbHtml.esc(text).replace("\n", "<br>") + "</html>";
            }
            case LinkTarget l -> "Click to see what makes this link";
            case MoreTarget m -> null;
        };
    }
}
