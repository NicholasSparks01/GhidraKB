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
package kb;

import docking.widgets.textfield.HintTextField;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Program;
import ghidra.util.Msg;
import ghidra.util.task.TaskMonitorAdapter;
import kb.graph.ForceLayout;
import kb.graph.GraphNode;
import kb.graph.GraphNode.Kind;
import kb.graph.KnowledgeGraph;
import kb.graph.KnowledgeGraphBuilder;
import kb.links.LinkCompletion;
import kb.model.KbPage;
import kb.storage.KbTargets;
import kb.subsystem.MemberTargets;
import kb.subsystem.Subsystem;
import kb.subsystem.Subsystem.Member;
import kb.subsystem.SubsystemService;
import kb.ui.KbTheme;
import kb.ui.WrapLayout;
import kb.ui.graph.DetailsPane;
import kb.ui.graph.KnowledgeGraphView;
import kb.ui.graph.NodeDetails;
import kb.ui.graph.NodeShapes;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JSplitPane;
import javax.swing.JToggleButton;
import javax.swing.SwingWorker;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Point;
import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The Knowledge Graph tab: builds the graph from the program in the
 * background, narrows it (kinds switched off, a focus), lays it out and
 * shows it. The view keeps its arrangement when only a little changed.
 */
class KnowledgeGraphController implements KnowledgeGraphView.Listener {

    private static final String[] DEPTHS = { "1 step away", "2 steps away", "3 steps away" };

    private final GraphHost host;
    private final Consumer<String> showSubsystem;
    private final Consumer<List<Member>> addToSubsystem;
    private final KnowledgeGraphView view = new KnowledgeGraphView(this);
    private final DetailsPane details = new DetailsPane(this::act);
    private final JPanel root = new JPanel(new BorderLayout());
    private final HintTextField search = new HintTextField("Find in graph");
    private final Map<Kind, JToggleButton> kinds = new EnumMap<>(Kind.class);
    private final JPanel focusBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
    private final JLabel focusLabel = new JLabel();
    private final JComboBox<String> depth = new JComboBox<>(DEPTHS);

    /** Everything, before narrowing; null until built. */
    private KnowledgeGraph whole;
    private Program builtFor;
    private Map<String, Integer> colors = Map.of();
    private final Set<Address> expanded = new LinkedHashSet<>();
    private String focus;
    /** To select once it's on screen. */
    private String reveal;

    // What the next update has to do; kept if an update is cut short.
    private boolean rebuild = true;
    private boolean fresh = true;
    private boolean pending = true;
    private Worker worker;

    KnowledgeGraphController(GraphHost host, Consumer<String> showSubsystem,
            Consumer<List<Member>> addToSubsystem) {
        this.host = host;
        this.showSubsystem = showSubsystem;
        this.addToSubsystem = addToSubsystem;

        JPanel bar = new JPanel(new WrapLayout(4, 4));
        bar.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        search.setColumns(16);
        search.setToolTipText("Pick out what has this in its name; Enter goes to the best match");
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                find(false);
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                find(false);
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                find(false);
            }
        });
        search.addActionListener(e -> find(true));
        bar.add(search);
        for (Kind k : Kind.values()) {
            JToggleButton b = new JToggleButton(k.plural(), NodeShapes.icon(k, true), true);
            b.addActionListener(e -> {
                b.setIcon(NodeShapes.icon(k, b.isSelected()));
                b.setForeground(b.isSelected() ? null : KbTheme.muted());
                update(false, false);
            });
            b.setMargin(new java.awt.Insets(2, 6, 2, 6));
            b.setFocusable(false);
            b.setToolTipText("Show or hide " + k.plural().toLowerCase());
            kinds.put(k, b);
            bar.add(b);
        }
        depth.addActionListener(e -> {
            if (focus != null) {
                update(false, true);
            }
        });
        JButton everything = new JButton("Show everything");
        everything.addActionListener(e -> focusOn(null));
        focusBar.add(focusLabel);
        focusBar.add(depth);
        focusBar.add(everything);
        focusBar.setBorder(BorderFactory.createEmptyBorder(0, 4, 4, 4));
        focusBar.setVisible(false);
        JPanel top = new JPanel(new BorderLayout());
        top.add(bar, BorderLayout.CENTER);
        top.add(focusBar, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, view, details);
        split.setResizeWeight(1);
        split.setBorder(BorderFactory.createEmptyBorder());
        root.add(top, BorderLayout.NORTH);
        root.add(split, BorderLayout.CENTER);
    }

    JComponent component() {
        return root;
    }

    KnowledgeGraphView view() {
        return view;
    }

    // ---- keeping up with the program ----

    /** Another program, or none. */
    void programChanged() {
        whole = null;
        expanded.clear();
        focus = null;
        reveal = null;
        fresh = true;
        invalidate();
    }

    /** Pages, subsystems or the program itself may have changed. */
    void invalidate() {
        update(true, false);
    }

    /** Its tab came on screen. */
    void shown() {
        if (pending) {
            update(false, false);
        }
    }

    private void update(boolean needsBuild, boolean startFresh) {
        rebuild |= needsBuild;
        fresh |= startFresh;
        pending = true;
        if (worker != null) {
            worker.stop();
            worker = null;
        }
        if (!root.isShowing()) {
            return;
        }
        pending = false;
        Program p = host.program();
        if (p == null || p.isClosed()) {
            whole = null;
            view.showMessage("No program open\nOpen a program to see its Knowledge Graph.");
            details.show("");
            return;
        }
        worker = new Worker(p);
        worker.execute();
    }

    private Set<Kind> hiddenKinds() {
        Set<Kind> hidden = EnumSet.noneOf(Kind.class);
        kinds.forEach((k, b) -> {
            if (!b.isSelected()) {
                hidden.add(k);
            }
        });
        return hidden;
    }

    /** Builds (if needed), narrows and lays out, off the Swing thread. */
    private final class Worker extends SwingWorker<Map<String, Point2D>, Void> {
        private final Program p;
        private final TaskMonitorAdapter monitor = new TaskMonitorAdapter(true);
        private final List<KbPage> pages = host.pages();
        private final List<Subsystem> subsystems;
        private final List<Address> expand = List.copyOf(expanded);
        private final Set<Kind> hidden = hiddenKinds();
        private final String around = focus;
        private final int steps = depth.getSelectedIndex() + 1;
        private final boolean build = rebuild || whole == null;
        private final boolean startFresh = fresh;
        private final KnowledgeGraph shown = view.graph();
        private final Map<String, Point2D> start = startFresh ? Map.of() : view.positions();
        private KnowledgeGraph all = whole;
        private KnowledgeGraph narrowed;

        Worker(Program p) {
            this.p = p;
            this.subsystems = new SubsystemService(p).loadAll();
        }

        void stop() {
            monitor.cancel();
        }

        @Override
        protected Map<String, Point2D> doInBackground() {
            if (build) {
                all = KnowledgeGraphBuilder.build(p, pages, subsystems, expand, monitor);
            }
            // What's being focused on stays, even if its kind is hidden.
            narrowed = all.filter(n -> !hidden.contains(n.kind()) || n.id().equals(around));
            if (around != null && all.node(around) != null) {
                narrowed = narrowed.around(around, steps);
            }
            if (narrowed.equals(shown) && !startFresh) {
                return null; // looks the same: leave it alone
            }
            return ForceLayout.layout(narrowed, start, monitor::isCancelled);
        }

        @Override
        protected void done() {
            if (worker != this || monitor.isCancelled()) {
                return;
            }
            worker = null;
            Map<String, Point2D> positions;
            try {
                positions = get();
            } catch (Exception e) {
                // The program changed or closed meanwhile: the change that
                // did it asks for another update.
                Msg.debug(KnowledgeGraphController.this, "Could not build the Knowledge Graph", e);
                pending = true;
                return;
            }
            boolean first = view.graph().size() == 0 || builtFor != p;
            whole = all;
            builtFor = p;
            rebuild = false;
            fresh = false;
            Map<String, Integer> newColors = new HashMap<>();
            subsystems.forEach(s -> newColors.put(KnowledgeGraphBuilder.subsystemId(s.id()), s.color()));
            if (narrowed.size() == 0) {
                view.showMessage(whole.size() == 0
                        ? "Nothing to show yet\nPages, what they link to, and subsystems appear here."
                        : "Everything is hidden\nTurn on a kind of item above.");
            } else if (positions != null) {
                view.show(narrowed, positions, newColors, first || startFresh);
            } else if (!newColors.equals(colors)) {
                view.show(narrowed, view.positions(), newColors, false);
            }
            colors = newColors;
            showCounts();
            showFocus();
            find(false);
            if (reveal != null && narrowed.node(reveal) != null) {
                view.select(reveal, true);
            }
            reveal = null;
            showDetails();
        }
    }

    private void showCounts() {
        Map<Kind, Integer> counts = new EnumMap<>(Kind.class);
        whole.nodes().forEach(n -> counts.merge(n.kind(), 1, Integer::sum));
        kinds.forEach((k, b) -> {
            int n = counts.getOrDefault(k, 0);
            b.setText(k.plural() + " " + n);
            // Kinds there are none of only take up room -- unless switched off.
            b.setVisible(n > 0);
        });
        root.revalidate();
    }

    private void showFocus() {
        GraphNode n = focus == null || whole == null ? null : whole.node(focus);
        if (focus != null && n == null) {
            focus = null; // deleted
        }
        focusBar.setVisible(n != null);
        if (n != null) {
            focusLabel.setText("Around " + n.label());
        }
    }

    private void showDetails() {
        GraphNode n = view.selected();
        details.show(whole == null ? "" : n == null ? NodeDetails.overview(view.graph())
                : NodeDetails.render(n, whole));
    }

    // ---- actions ----

    /** Shows only what's near this node; null for everything. */
    private void focusOn(String id) {
        focus = id;
        reveal = id;
        showFocus();
        update(false, true);
    }

    /** Selects a page and brings it to the middle. */
    void revealPage(String pageId) {
        String id = KnowledgeGraphBuilder.pageId(pageId);
        reveal = id;
        if (focus != null) {
            focusOn(null);
            reveal = id;
        } else {
            update(false, false);
        }
    }

    private void find(boolean go) {
        String query = search.getText().trim();
        if (query.isEmpty()) {
            view.setMatches(null);
            return;
        }
        List<LinkCompletion.Candidate> names = new ArrayList<>();
        for (GraphNode n : view.graph().nodes()) {
            names.add(new LinkCompletion.Candidate(n.label(), n.id(), ""));
        }
        List<LinkCompletion.Candidate> found = LinkCompletion.rank(names, query, 500);
        Set<String> ids = new HashSet<>();
        found.forEach(c -> ids.add(c.insert()));
        view.setMatches(ids);
        if (go && !found.isEmpty()) {
            view.select(found.get(0).insert(), true);
            showDetails();
        }
    }

    private void act(String action, String id) {
        GraphNode n = whole == null ? null : whole.node(id);
        if (n == null) {
            return;
        }
        switch (action) {
            case "open" -> nodeOpened(n);
            case "focus" -> focusOn(id);
            case "expand" -> expand(n);
            case "document" -> host.onDocumentFunction(n.ref().getTarget());
            case "select" -> {
                if (view.graph().node(id) != null) {
                    view.select(id, true);
                    showDetails();
                } else {
                    focusOn(id); // hidden by the current focus or filter
                }
            }
            default -> {
            }
        }
    }

    private void expand(GraphNode function) {
        Address entry = KbTargets.parseAddress(host.program(), function.ref().getTarget());
        if (entry != null && expanded.add(entry)) {
            reveal = function.id();
            update(true, false);
        }
    }

    @Override
    public void nodeSelected(GraphNode node) {
        showDetails();
    }

    @Override
    public void nodeOpened(GraphNode node) {
        if (node.kind() == Kind.SUBSYSTEM) {
            showSubsystem.accept(node.id().substring(KnowledgeGraphBuilder.subsystemId("").length()));
        } else {
            host.openReference(node.ref());
        }
    }

    @Override
    public void nodeMenu(GraphNode node, Point at) {
        JPopupMenu menu = new JPopupMenu();
        item(menu, node.kind() == Kind.PAGE ? "Open Page"
                : node.kind() == Kind.SUBSYSTEM ? "Show in Subsystem Map" : "Go To", () -> nodeOpened(node));
        item(menu, "Focus on This", () -> focusOn(node.id()));
        if (node.kind() == Kind.FUNCTION) {
            item(menu, "Show Callers and Callees", () -> expand(node));
            item(menu, "New Page About It\u2026", () -> host.onDocumentFunction(node.ref().getTarget()));
        }
        Member member = member(node);
        if (member != null) {
            item(menu, "Add to Subsystem\u2026", () -> addToSubsystem.accept(List.of(member)));
        }
        menu.show(view, at.x, at.y);
    }

    private Member member(GraphNode node) {
        Program p = host.program();
        if (p == null || node.ref() == null) {
            return null;
        }
        if (node.kind() == Kind.FUNCTION) {
            var f = KbTargets.findFunction(p, node.ref().getTarget());
            return f == null ? null : MemberTargets.of(f);
        }
        if (node.kind() == Kind.DATATYPE) {
            var dt = KbTargets.findDataType(p, node.ref().getTarget());
            return dt == null ? null : MemberTargets.of(dt);
        }
        return null;
    }

    static void item(JPopupMenu menu, String text, Runnable action) {
        JMenuItem i = new JMenuItem(text);
        i.addActionListener(e -> action.run());
        menu.add(i);
    }
}
