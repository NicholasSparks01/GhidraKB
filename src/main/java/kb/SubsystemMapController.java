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

import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Program;
import ghidra.program.model.data.DataType;
import ghidra.util.Msg;
import ghidra.util.task.TaskMonitorAdapter;
import kb.links.ReferenceCandidates;
import kb.model.KbPage;
import kb.model.KbReference;
import kb.storage.CurrentUser;
import kb.storage.KbTargets;
import kb.storage.Transactions;
import kb.subsystem.MemberTargets;
import kb.subsystem.Subsystem;
import kb.subsystem.Subsystem.Member;
import kb.subsystem.Subsystem.MemberKind;
import kb.subsystem.Subsystem.Position;
import kb.subsystem.SubsystemAnalysis;
import kb.subsystem.SubsystemAnalysis.Group;
import kb.subsystem.SubsystemAnalysis.Link;
import kb.subsystem.SubsystemService;
import kb.ui.graph.DetailsPane;
import kb.ui.graph.GraphColors;
import kb.ui.graph.SubsystemDetails;
import kb.ui.graph.SubsystemDialogs;
import kb.ui.graph.SubsystemMapView;
import kb.ui.graph.SubsystemMapView.BoxTarget;
import kb.ui.graph.SubsystemMapView.LinkTarget;
import kb.ui.graph.SubsystemMapView.MemberTarget;
import kb.ui.graph.SubsystemMapView.Target;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JSplitPane;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.Point;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The Subsystem Map tab: works out the map in the background whenever the
 * program changes, and carries out the analyst's edits. Every edit goes
 * into the program as one undoable step; the change it causes brings the
 * map up to date.
 */
class SubsystemMapController implements SubsystemMapView.Listener {

    private static final String TITLE = "Subsystem Map";

    private final GraphHost host;
    private final SubsystemMapView view = new SubsystemMapView(this);
    private final DetailsPane details = new DetailsPane(this::act);
    private final JPanel root = new JPanel(new BorderLayout());

    private SubsystemAnalysis map = SubsystemAnalysis.EMPTY;
    private Program shownFor;
    private long shownKey = -1;
    private String reveal;
    private boolean pending = true;
    private boolean arrange = true;
    private Worker worker;

    SubsystemMapController(GraphHost host) {
        this.host = host;
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, view, details);
        split.setResizeWeight(1);
        split.setBorder(BorderFactory.createEmptyBorder());
        root.add(split, BorderLayout.CENTER);
    }

    JComponent component() {
        return root;
    }

    SubsystemMapView view() {
        return view;
    }

    // ---- keeping up with the program ----

    void programChanged() {
        map = SubsystemAnalysis.EMPTY;
        reveal = null;
        arrange = true;
        shownKey = -1;
        invalidate();
    }

    void invalidate() {
        pending = true;
        shown();
    }

    /** Its tab came on screen, or may have something new to show. */
    void shown() {
        if (!pending) {
            return;
        }
        if (worker != null) {
            worker.monitor.cancel();
            worker = null;
        }
        if (!root.isShowing()) {
            return;
        }
        pending = false;
        Program p = host.program();
        if (p == null || p.isClosed()) {
            view.showMessage("No program open\nOpen a program to see its subsystems.");
            details.show("");
            return;
        }
        if (p == shownFor && p.getModificationNumber() == shownKey) {
            finish();
            return;
        }
        worker = new Worker(p);
        worker.execute();
    }

    private final class Worker extends SwingWorker<SubsystemAnalysis, Void> {
        private final Program p;
        private final long key;
        private final List<Subsystem> subsystems;
        private final List<KbPage> pages = host.pages();
        private final TaskMonitorAdapter monitor = new TaskMonitorAdapter(true);

        Worker(Program p) {
            this.p = p;
            this.key = p.getModificationNumber();
            this.subsystems = new SubsystemService(p).loadAll();
        }

        @Override
        protected SubsystemAnalysis doInBackground() {
            return SubsystemAnalysis.compute(p, subsystems, host.knowledgeMap(p, pages), monitor);
        }

        @Override
        protected void done() {
            if (worker != this || monitor.isCancelled()) {
                return;
            }
            worker = null;
            try {
                map = get();
            } catch (Exception e) {
                // The program changed or closed meanwhile: the change that
                // did it asks for another update.
                Msg.debug(SubsystemMapController.this, "Could not work out the Subsystem Map", e);
                pending = true;
                return;
            }
            shownFor = p;
            shownKey = key;
            if (map.groups().isEmpty()) {
                view.showMessage("No subsystems yet\nGroup functions and data types by what they're for: "
                        + "firmware update, networking, a serial protocol\u2026\nRight-click a function in the "
                        + "Listing and choose Knowledge Base \u2192 Add to Subsystem, or make one from the toolbar.");
                arrange = true;
            } else {
                view.show(map, arrange);
                arrange = false;
            }
            finish();
        }
    }

    private void finish() {
        if (reveal != null && map.group(reveal) != null) {
            view.select(new BoxTarget(reveal), true);
        }
        reveal = null;
        showDetails();
    }

    private void showDetails() {
        details.show(switch (view.selected()) {
            case null -> SubsystemDetails.overview(map);
            case LinkTarget l -> {
                Link link = link(l);
                yield link == null ? SubsystemDetails.overview(map) : SubsystemDetails.link(map, link);
            }
            case Target t -> {
                Group g = selectedGroup();
                yield g == null ? SubsystemDetails.overview(map)
                        : SubsystemDetails.subsystem(map, g, page(g.subsystem()) != null);
            }
        });
    }

    private Link link(LinkTarget t) {
        return map.links().stream().filter(l -> l.fromId().equals(t.fromId()) && l.toId().equals(t.toId()))
                .findFirst().orElse(null);
    }

    private Group selectedGroup() {
        return switch (view.selected()) {
            case BoxTarget b -> map.group(b.id());
            case MemberTarget m -> map.group(m.id());
            case null, default -> null;
        };
    }

    private KbPage page(Subsystem s) {
        return host.pages().stream().filter(p -> p.getId().equals(s.pageId())).findFirst().orElse(null);
    }

    // ---- actions ----

    /** Selects a subsystem and brings it to the middle. */
    void reveal(String id) {
        reveal = id;
        invalidate();
    }

    /** The service for the open program; null (after saying so) if none. */
    private SubsystemService service() {
        Program p = host.program();
        if (p == null || p.isClosed()) {
            Msg.showWarn(this, root, TITLE, "Open a program first.");
            return null;
        }
        return new SubsystemService(p);
    }

    void createSubsystem() {
        SubsystemService service = service();
        if (service == null) {
            return;
        }
        SubsystemDialogs.Details d = SubsystemDialogs.details(root, "New Subsystem",
                new SubsystemDialogs.Details("", "", unusedColor(service.loadAll())));
        if (d != null) {
            Subsystem s = Subsystem.create(d.name(), d.description(), d.color());
            service.create(s);
            reveal(s.id());
        }
    }

    /** The first color nothing has yet, or else the least used one. */
    private static int unusedColor(List<Subsystem> all) {
        int best = 0;
        long fewest = Long.MAX_VALUE;
        for (int c = 0; c < GraphColors.SUBSYSTEM_COLORS; c++) {
            int color = c;
            long used = all.stream().filter(s -> Math.floorMod(s.color(), GraphColors.SUBSYSTEM_COLORS) == color)
                    .count();
            if (used < fewest) {
                fewest = used;
                best = c;
            }
        }
        return best;
    }

    /** Asks which subsystem to add these to, and does. Returns its id, or
     *  null if cancelled. */
    String addToSubsystem(List<Member> members) {
        SubsystemService service = service();
        if (service == null || members.isEmpty()) {
            return null;
        }
        List<Subsystem> all = service.loadAll();
        String what = members.size() == 1 ? members.get(0).name() : members.size() + " items";
        SubsystemDialogs.Choice choice = SubsystemDialogs.choose(root.isShowing() ? root : null, all, what);
        if (choice == null) {
            return null;
        }
        if (choice.id() != null) {
            service.addMembers(choice.id(), members);
            return choice.id();
        }
        Subsystem s = Subsystem.create(choice.name(), "", unusedColor(all)).adding(members);
        service.create(s);
        return s.id();
    }

    /** Forgets where boxes were dragged to. */
    void arrangeAutomatically() {
        SubsystemService service = service();
        if (service == null) {
            return;
        }
        Map<String, Position> none = new HashMap<>();
        map.groups().forEach(g -> none.put(g.subsystem().id(), null));
        service.setPositions(none);
        arrange = true;
        shownKey = -1;
        invalidate();
    }

    private void act(String action, String argument) {
        switch (action) {
            case "new" -> createSubsystem();
            case "subsystem" -> {
                view.select(new BoxTarget(argument), true);
                showDetails();
            }
            case "link" -> {
                String[] ends = argument.split(" ");
                view.select(new LinkTarget(ends[0], ends[1]), false);
                showDetails();
            }
            case "function" -> host.openReference(new KbReference(KbReference.Type.FUNCTION, argument, null));
            case "datatype" -> host.openReference(new KbReference(KbReference.Type.DATATYPE, argument, null));
            default -> {
                Group g = selectedGroup();
                if (g != null) {
                    actOn(g.subsystem(), action, argument);
                }
            }
        }
    }

    private void actOn(Subsystem s, String action, String argument) {
        SubsystemService service = service();
        if (service == null) {
            return;
        }
        switch (action) {
            case "edit" -> edit(s);
            case "add" -> pick(s);
            case "page" -> openPage(s);
            case "join" -> {
                Function f = KbTargets.findFunction(host.program(), argument);
                if (f != null) {
                    service.addMembers(s.id(), List.of(MemberTargets.of(f)));
                }
            }
            case "remove" -> {
                int i = Integer.parseInt(argument);
                if (i >= 0 && i < s.members().size()) {
                    service.removeMember(s.id(), s.members().get(i));
                }
            }
            default -> {
            }
        }
    }

    private void edit(Subsystem s) {
        SubsystemDialogs.Details d = SubsystemDialogs.details(root, "Edit Subsystem",
                new SubsystemDialogs.Details(s.name(), s.description(), s.color()));
        if (d != null) {
            service().editDetails(s.id(), d.name(), d.description(), d.color());
        }
    }

    private void delete(Subsystem s) {
        int answer = JOptionPane.showConfirmDialog(root, "Delete the subsystem \u201c" + s.name()
                + "\u201d?\n\nIts functions, data types and page stay. Edit \u2192 Undo in the CodeBrowser brings it back.",
                "Delete Subsystem", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (answer == JOptionPane.OK_OPTION) {
            service().delete(s.id());
        }
    }

    private void pick(Subsystem s) {
        SubsystemDialogs.Picked picked;
        try {
            picked = SubsystemDialogs.pick(root, s.name(), host::suggestLinks);
        } finally {
            host.linkSuggestionsDone();
        }
        if (picked == null) {
            return;
        }
        List<Member> members = new ArrayList<>();
        for (String target : picked.targets()) {
            if (picked.type() == KbReference.Type.FUNCTION) {
                Function f = KbTargets.findFunction(host.program(), target);
                if (f != null) {
                    members.add(MemberTargets.of(f));
                }
            } else {
                DataType dt = KbTargets.findDataType(host.program(), target);
                if (dt != null) {
                    members.add(MemberTargets.of(dt));
                }
            }
        }
        service().addMembers(s.id(), members);
    }

    /** Opens the subsystem's page, writing a first version if it has none. */
    private void openPage(Subsystem s) {
        KbPage page = page(s);
        if (page == null) {
            Program p = host.program();
            KbPage[] made = new KbPage[1];
            Transactions.run(p, "Write subsystem page", () -> {
                made[0] = new PageService(p).createPage(s.name(), null, CurrentUser.get(), firstPage(p, s));
                new SubsystemService(p).setPage(s.id(), made[0].getId());
            });
            page = made[0];
            host.pagesChangedElsewhere();
        }
        host.openReference(new KbReference(KbReference.Type.PAGE, page.getId(), null));
    }

    static String firstPage(Program p, Subsystem s) {
        StringBuilder b = new StringBuilder();
        b.append(s.description().isBlank() ? "What this subsystem does, in a sentence or two." : s.description())
                .append("\n\n");
        List<String> functions = new ArrayList<>();
        List<String> types = new ArrayList<>();
        for (Member m : s.members()) {
            if (m.kind() == MemberKind.FUNCTION) {
                Function f = MemberTargets.function(p, m);
                if (f != null) {
                    functions.add("- " + ReferenceCandidates.functionLink(p, f).toMarkdown() + "\n");
                }
            } else if (MemberTargets.dataType(p, m) != null) {
                types.add("- " + new KbReference(KbReference.Type.DATATYPE, m.target(), null).toMarkdown() + "\n");
            }
        }
        if (!functions.isEmpty()) {
            b.append("## Functions\n\n").append(String.join("", functions)).append('\n');
        }
        if (!types.isEmpty()) {
            b.append("## Data types\n\n").append(String.join("", types)).append('\n');
        }
        return b.append("## Open questions\n\n- [ ] \n").toString();
    }

    // ---- SubsystemMapView.Listener ----

    @Override
    public void selected(Target target) {
        showDetails();
    }

    @Override
    public void opened(Target target) {
        if (target instanceof MemberTarget m) {
            host.openReference(new KbReference(m.member().kind() == MemberKind.FUNCTION ? KbReference.Type.FUNCTION
                    : KbReference.Type.DATATYPE, currentTarget(m), null));
        } else if (target instanceof BoxTarget b) {
            edit(map.group(b.id()).subsystem());
        }
    }

    /** A function's present address, however its member names it. */
    private String currentTarget(MemberTarget m) {
        Function f = MemberTargets.function(host.program(), m.member());
        return f != null ? f.getEntryPoint().toString()
                : m.member().kind() == MemberKind.FUNCTION ? m.member().name() : m.member().target();
    }

    @Override
    public void arranged(Map<String, Position> positions) {
        SubsystemService service = service();
        if (service != null) {
            service.setPositions(positions);
        }
    }

    @Override
    public void memberMoved(String fromId, String toId, Member member) {
        SubsystemService service = service();
        if (service != null) {
            service.moveMember(fromId, toId, member);
        }
    }

    @Override
    public void menu(Target target, Point at) {
        JPopupMenu menu = new JPopupMenu();
        if (target == null) {
            KnowledgeGraphController.item(menu, "New Subsystem\u2026", this::createSubsystem);
            KnowledgeGraphController.item(menu, "Arrange Automatically", this::arrangeAutomatically);
        } else if (target instanceof MemberTarget m) {
            KnowledgeGraphController.item(menu, m.member().kind() == MemberKind.FUNCTION ? "Go To Function"
                    : "Show Data Type", () -> opened(m));
            KnowledgeGraphController.item(menu, "Also Add to\u2026", () -> addToSubsystem(List.of(m.member())));
            KnowledgeGraphController.item(menu, "Remove from " + map.group(m.id()).subsystem().name(),
                    () -> service().removeMember(m.id(), m.member()));
        } else if (target instanceof BoxTarget b) {
            Subsystem s = map.group(b.id()).subsystem();
            KnowledgeGraphController.item(menu, "Add Functions or Types\u2026", () -> pick(s));
            KnowledgeGraphController.item(menu, page(s) != null ? "Open Its Page" : "Write a Page About It",
                    () -> openPage(s));
            KnowledgeGraphController.item(menu, "Edit\u2026", () -> edit(s));
            KnowledgeGraphController.item(menu, "Delete\u2026", () -> delete(s));
        } else {
            return;
        }
        menu.show(view, at.x, at.y);
    }
}
