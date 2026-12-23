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
package kb.ui;

import ghidra.program.model.address.Address;
import ghidra.program.model.data.DataType;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Program;
import kb.model.KbPage;
import kb.model.KbReference;
import kb.proposals.Outcome;
import kb.proposals.Proposal;
import kb.proposals.Proposal.Kind;
import kb.proposals.Proposal.State;
import kb.proposals.Proposals;
import kb.storage.LinkChecker;
import kb.subsystem.MemberTargets;
import kb.subsystem.Subsystem;
import kb.subsystem.Subsystem.Member;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JEditorPane;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.event.HyperlinkEvent;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.TreeSet;
import java.util.regex.Matcher;

/**
 * Where a person decides on what agents proposed: the proposals, what the chosen
 * one would change, and Accept, Edit and Reject. What it shows is what Accept
 * does; if that has changed, it shows that instead of doing it.
 */
public final class ProposalPanel extends JPanel {

    /** What it needs from the rest of the Knowledge Base. */
    public interface Host {
        /** Null if none is open. */
        Program program();

        /** Who accepts. */
        String reviewer();

        /** Everything there is, templates left out. */
        List<KbPage> pages();

        /** Whether the page is open in the editor. */
        boolean isEditing(String pageId);

        /** Goes there. */
        void openReference(KbReference ref);

        /** Reload the pages. */
        void pagesChangedElsewhere();
    }

    private static final String COMPARE = "compare";
    private static final String WRITE = "write";

    private final Host host;
    private final SectionHeader waitingHeader = new SectionHeader("Waiting");
    private final JList<Proposal> waiting = list("proposals.waiting");
    private final JList<Proposal> decided = list("proposals.decided");
    private final JEditorPane header = new JEditorPane("text/html", "");
    private final DiffView changes = new DiffView(480, 320);
    private final JEditorPane preview = new JEditorPane("text/html", "");
    private final JTabbedPane tabs = new JTabbedPane();
    private final DiffView meanwhile = new DiffView(480, 130);
    private final JTextArea text = new JTextArea();
    private final CardLayout cards = new CardLayout();
    private final JPanel middle = new JPanel(cards);
    private final JButton accept = new JButton("Accept");
    private final JButton edit = new JButton("Edit\u2026");
    private final JButton reject = new JButton("Reject\u2026");
    private final JButton putBack = new JButton("Put Back");
    private final JButton acceptEdited = new JButton("Accept as Edited");
    private final JButton cancel = new JButton("Cancel");

    private Proposal shown;
    private Outcome outcome;
    private boolean writing;
    private boolean filling;
    private String last = "";

    public ProposalPanel(Host host) {
        super(new BorderLayout());
        this.host = host;

        JPanel above = new JPanel(new BorderLayout());
        above.add(waitingHeader, BorderLayout.NORTH);
        above.add(scroll(waiting), BorderLayout.CENTER);
        JPanel below = new JPanel(new BorderLayout());
        below.add(new SectionHeader("Decided"), BorderLayout.NORTH);
        below.add(scroll(decided), BorderLayout.CENTER);
        JSplitPane left = new JSplitPane(JSplitPane.VERTICAL_SPLIT, above, below);
        left.setResizeWeight(0.6);
        left.setBorder(BorderFactory.createEmptyBorder());
        left.setPreferredSize(new Dimension(220, 420));

        for (JEditorPane p : List.of(header, preview)) {
            p.setEditable(false);
            p.addHyperlinkListener(this::onLink);
        }
        header.setName("proposals.header");
        preview.setName("proposals.preview");
        header.setBorder(BorderFactory.createEmptyBorder());
        tabs.addTab("Changes", changes.component());
        tabs.addTab("Preview", scroll(preview));
        tabs.setToolTipTextAt(0, "The text itself, with everything that's in it");
        tabs.setToolTipTextAt(1, "The whole page as it would look");
        tabs.addChangeListener(e -> preview());
        text.setName("proposals.text");
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setMargin(new java.awt.Insets(8, 10, 8, 10));
        JPanel write = new JPanel(new BorderLayout(0, 6));
        write.add(meanwhile.component(), BorderLayout.NORTH);
        write.add(new JScrollPane(text), BorderLayout.CENTER);
        middle.add(tabs, COMPARE);
        middle.add(write, WRITE);

        accept.setToolTipText("Make this change. Edit > Undo takes it back.");
        accept.addActionListener(e -> accept(null));
        edit.setToolTipText("Change the text first, then accept it");
        edit.addActionListener(e -> write());
        reject.setToolTipText("Turn down what's selected");
        reject.addActionListener(e -> reject());
        putBack.setToolTipText("Decide on it again. If it was accepted, this doesn't undo that.");
        putBack.addActionListener(e -> new Proposals(host.program()).reopen(shown));
        acceptEdited.addActionListener(e -> accept(text.getText()));
        cancel.addActionListener(e -> stopWriting());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6));
        List.of(accept, edit, reject, putBack, acceptEdited, cancel).forEach(buttons::add);

        JScrollPane about = new JScrollPane(header) {
            @Override
            public Dimension getPreferredSize() {
                Dimension d = super.getPreferredSize();
                return new Dimension(d.width, Math.min(d.height, 190)); // a long reason scrolls
            }
        };
        about.setBorder(BorderFactory.createEmptyBorder());
        about.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                about.revalidate(); // its height depends on its width
            }
        });
        JPanel right = new JPanel(new BorderLayout());
        right.add(about, BorderLayout.NORTH);
        right.add(middle, BorderLayout.CENTER);
        right.add(buttons, BorderLayout.SOUTH);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setBorder(BorderFactory.createEmptyBorder());
        add(split, BorderLayout.CENTER);

        waiting.addListSelectionListener(e -> chosen(waiting, decided));
        decided.addListSelectionListener(e -> chosen(decided, waiting));
        update();
    }

    private static JList<Proposal> list(String name) {
        JList<Proposal> list = new JList<>();
        list.setName(name);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean selected,
                    boolean focused) {
                Proposal p = (Proposal) value;
                super.getListCellRendererComponent(l, "<html>" + DiffView.esc(name(p)) + "<br><small>"
                        + DiffView.esc(p.isWaiting() ? p.agent() + ", " + when(p.at())
                                : words(p.state()) + ", " + when(p.decidedAt())) + "</small></html>",
                        index, selected, focused);
                setBorder(BorderFactory.createEmptyBorder(3, 10, 3, 8));
                return this;
            }
        });
        return list;
    }

    private static JScrollPane scroll(Component c) {
        JScrollPane s = new JScrollPane(c);
        s.setBorder(BorderFactory.createEmptyBorder());
        return s;
    }

    private static String name(Proposal p) {
        String title = DiffView.visible(p.title());
        return switch (p.kind()) {
            case PAGE -> "New: " + title;
            case EDIT -> title;
            case SUBSYSTEM -> "Subsystem: " + title;
        };
    }

    private static String words(State s) {
        return switch (s) {
            case WAITING -> "waiting";
            case ACCEPTED -> "accepted";
            case EDITED -> "accepted after editing";
            case REJECTED -> "rejected";
            case WITHDRAWN -> "taken back by the agent";
        };
    }

    private static String when(long at) {
        String day = new SimpleDateFormat("MMM d").format(new Date(at));
        String time = new SimpleDateFormat("HH:mm").format(new Date(at));
        return day.equals(new SimpleDateFormat("MMM d").format(new Date())) ? time : day + ", " + time;
    }

    // ---- what's shown ----

    /** Brings everything up to date. What someone is writing stays. */
    public void update() {
        Program program = host.program();
        List<Proposal> all = program == null || program.isClosed() ? List.of() : new Proposals(program).all();
        List<Proposal> open = all.stream().filter(Proposal::isWaiting).toList();
        filling = true;
        try {
            fill(waiting, open);
            fill(decided, all.stream().filter(p -> !p.isWaiting()).toList());
        } finally {
            filling = false;
        }
        waitingHeader.setNote(open.isEmpty() ? "" : String.valueOf(open.size()));
        String id = shown == null ? null : shown.id();
        Proposal now = all.stream().filter(p -> p.id().equals(id)).findFirst().orElse(null);
        if (writing && now != null && now.isWaiting()) {
            return;
        }
        if (now == null || shown.isWaiting() && !now.isWaiting()) {
            now = open.isEmpty() ? now : open.get(0); // on to the next
        }
        writing = false;
        show(now);
    }

    private void fill(JList<Proposal> list, List<Proposal> now) {
        List<String> selected = list.getSelectedValuesList().stream().map(Proposal::id).toList();
        list.setListData(now.toArray(Proposal[]::new));
        for (int i = 0; i < now.size(); i++) {
            if (selected.contains(now.get(i).id())) {
                list.addSelectionInterval(i, i);
            }
        }
    }

    private void chosen(JList<Proposal> in, JList<Proposal> other) {
        if (filling || in.getSelectedValue() == null) {
            return;
        }
        filling = true;
        other.clearSelection();
        filling = false;
        show(in.getSelectedValue());
    }

    private void show(Proposal p) {
        shown = p;
        outcome = p == null || !p.isWaiting() ? null : new Proposals(host.program()).check(p);
        if (p != null) {
            JList<Proposal> in = p.isWaiting() ? waiting : decided;
            filling = true;
            (in == waiting ? decided : waiting).clearSelection();
            if (!in.getSelectedValuesList().contains(p)) {
                in.setSelectedValue(p, true);
            }
            filling = false;
        }
        render();
    }

    private void render() {
        Program program = host.program();
        boolean open = outcome != null;
        String closed = open ? new Proposals(program).closed() : null;
        header.setText(shown == null ? page("<div class='title'>Nothing to review</div><div class='muted'>"
                + (program == null ? "No program is open." : "What AI agents propose for " + DiffView.esc(
                        program.getName()) + " waits here until you accept or reject it.") + "</div>")
                : page(about(shown, closed)));
        String html = shown == null ? "" : open ? compared() : asked(shown);
        if (!html.equals(last)) {
            last = html;
            changes.show(html);
        }
        boolean page = open && outcome.after() != null;
        tabs.setEnabledAt(1, page);
        if (page) {
            preview();
        } else {
            tabs.setSelectedIndex(0);
        }
        middle.setVisible(shown != null);
        cards.show(middle, writing ? WRITE : COMPARE);
        waiting.setEnabled(!writing);
        decided.setEnabled(!writing);
        accept.setVisible(open && !writing);
        accept.setEnabled(open && outcome.fits() && closed == null);
        edit.setVisible(open && !writing && outcome.after() != null);
        edit.setEnabled(open && outcome.editable() && closed == null);
        reject.setVisible(open && !writing);
        putBack.setVisible(shown != null && !open && shown.state() != State.WITHDRAWN);
        acceptEdited.setVisible(writing);
        cancel.setVisible(writing);
        revalidate();
        repaint();
    }

    /** Drawn when it's looked at: diagrams take a moment. */
    private void preview() {
        if (tabs.getSelectedIndex() == 1 && outcome != null && outcome.after() != null) {
            preview.setText(new MarkdownRenderer().render(outcome.after().getMarkdownBody(), null, checker()));
            preview.setCaretPosition(0);
        }
    }

    private LinkChecker checker() {
        List<KbPage> pages = new ArrayList<>(host.pages());
        pages.add(outcome.after());
        return new LinkChecker(host.program(), pages);
    }

    private String about(Proposal p, String closed) {
        StringBuilder h = new StringBuilder("<div class='title'>");
        h.append(switch (p.kind()) {
            case PAGE -> "New page";
            case EDIT -> "Edit";
            case SUBSYSTEM -> outcome == null || outcome.groupBefore() != null ? "Subsystem" : "New subsystem";
        }).append(" \u201c").append(esc(p.title())).append("\u201d</div><div class='muted'>").append(esc(p.agent()))
                .append(", ").append(when(p.at()));
        if (!p.isWaiting()) {
            h.append(" \u2013 ").append(words(p.state())).append(", ").append(when(p.decidedAt()));
        }
        h.append("</div>");
        if (!p.reason().isBlank()) {
            h.append("<div><b>Why:</b> ").append(esc(p.reason())).append("</div>");
        }
        if (!p.evidence().isEmpty()) {
            h.append("<div><b>Look at:</b> ");
            p.evidence().forEach(e -> h.append(link(e)).append("&nbsp; "));
            h.append("</div>");
        }
        if (!p.note().isBlank()) {
            h.append("<div><b>Rejected because:</b> ").append(esc(p.note())).append("</div>");
        }
        if (outcome != null) {
            if (closed != null) {
                h.append(warning(closed));
            }
            if (outcome.problem() != null) {
                h.append(warning(outcome.problem() + (p.kind() == Kind.EDIT && outcome.editable()
                        ? " You can still use Edit to put in what's right." : "")));
            }
            if (outcome.note() != null) {
                h.append(warning(outcome.note()));
            }
            String dead = deadLinks();
            if (!dead.isEmpty()) {
                h.append(warning("These links lead nowhere: " + dead));
            }
        }
        return h.toString();
    }

    private String deadLinks() {
        if (outcome.after() == null) {
            return "";
        }
        LinkChecker checker = checker();
        TreeSet<String> dead = new TreeSet<>();
        outcome.after().getReferences().stream().filter(checker).forEach(r -> dead.add(r.getTarget()));
        if (outcome.before() != null) {
            outcome.before().getReferences().forEach(r -> dead.remove(r.getTarget())); // not its doing
        }
        return String.join(", ", dead);
    }

    private static String warning(String s) {
        return "<div class='warning'>" + esc(s) + "</div>";
    }

    private static String esc(String s) {
        return DiffView.esc(DiffView.visible(s));
    }

    /** {@code [[function:main]]} as something to click. */
    private String link(String markdown) {
        Matcher m = KbReference.LINK.matcher(markdown);
        if (!m.matches() || KbReference.typeOf(m.group(1), m.group(2)) == null) {
            return esc(markdown);
        }
        KbReference ref = new KbReference(KbReference.typeOf(m.group(1), m.group(2)), m.group(2), null);
        String name = esc(ref.getTarget());
        return !new LinkChecker(host.program(), host.pages()).resolves(ref) ? name + " (gone)"
                : "<a href='kb://" + ref.getType().name().toLowerCase(Locale.ROOT) + "/"
                        + URLEncoder.encode(ref.getTarget(), StandardCharsets.UTF_8).replace("+", "%20") + "'>" + name
                        + "</a>";
    }

    private static String page(String body) {
        java.awt.Font f = KbTheme.uiFont();
        return "<html><head><style>body { font-family: '" + f.getFamily() + "'; font-size: " + f.getSize()
                + "pt; color: " + KbTheme.hex(KbTheme.foreground()) + "; margin: 8px 10px 8px 10px; }"
                + " div { margin-bottom: 3px; } a { color: " + KbTheme.hex(KbTheme.accent()) + "; }"
                + " .title { font-size: " + (f.getSize() + 3) + "pt; font-weight: bold; }"
                + " .muted { color: " + KbTheme.hex(KbTheme.muted()) + "; }"
                + " .warning { color: " + KbTheme.hex(KbTheme.error()) + "; }</style></head><body>" + body
                + "</body></html>";
    }

    /** What accepting it would change. */
    private String compared() {
        if (outcome.after() == null && outcome.groupAfter() == null) {
            return asked(shown);
        }
        if (outcome.groupAfter() != null) {
            Subsystem a = outcome.groupBefore();
            Subsystem b = outcome.groupAfter();
            return DiffView.field("Description", a == null ? "" : a.description(), b.description())
                    + DiffView.lines(a == null ? "" : members(a.members()), members(b.members()), true);
        }
        KbPage a = outcome.before();
        KbPage b = outcome.after();
        return (a == null ? "<div class='meta'>Under: " + esc(above(b)) + "</div>" : "")
                + DiffView.field("Tags", a == null ? "" : tags(a.getTags()), tags(b.getTags()))
                + DiffView.lines(a == null ? "" : a.getMarkdownBody(), b.getMarkdownBody(), true);
    }

    private String above(KbPage page) {
        return host.pages().stream().filter(p -> p.getId().equals(page.getParentId())).map(KbPage::getTitle)
                .findFirst().orElse("nothing, at the top");
    }

    /** What it asked for, for one that's been decided on: the page has moved
     *  on since. */
    private String asked(Proposal p) {
        StringBuilder h = new StringBuilder();
        h.append(DiffView.field("Tags", tags(p.removeTags()), tags(p.addTags())));
        if (!p.status().isEmpty()) {
            h.append("<div class='meta'>Status: ").append(esc(p.status())).append("</div>");
        }
        p.edits().forEach(e -> h.append(DiffView.lines(e.find(), e.replace(), false)).append("<br>"));
        if (p.kind() == Kind.SUBSYSTEM) {
            h.append(DiffView.field("Description", "", p.text())).append(DiffView.lines("", members(p.members()), false));
        } else if (!p.text().isEmpty()) {
            h.append(DiffView.lines("", p.text(), false));
        }
        return h.toString();
    }

    private static String tags(List<String> tags) {
        return String.join(", ", tags);
    }

    private String members(List<Member> members) {
        Program program = host.program();
        StringBuilder s = new StringBuilder();
        for (Member m : members) {
            Function f = MemberTargets.function(program, m);
            DataType type = MemberTargets.dataType(program, m);
            Address at = f == null ? null : f.getEntryPoint();
            s.append(at != null ? "function " + f.getName() + " at " + at : type != null ? "type " + type.getPathName()
                    : m.name() + " (no longer in the program)").append('\n');
        }
        return s.toString();
    }

    // ---- deciding ----

    private void accept(String edited) {
        Proposal p = shown;
        if (p.kind() == Kind.EDIT && host.isEditing(p.target())) {
            say("You're writing in this page right now. Finish that first.");
            return;
        }
        Outcome now = new Proposals(host.program()).accept(p, outcome, edited, host.reviewer());
        if (now == null) {
            writing = false;
            host.pagesChangedElsewhere();
            update();
            return;
        }
        Outcome before = outcome;
        outcome = now;
        if (edited == null || !now.editable()) {
            writing = false;
            render();
            say("This has changed since it was shown. Here's how it is now; nothing has been accepted yet.");
            return;
        }
        render();
        meanwhile.show("<div class='meta'><b>The page has changed since you began. What you wrote doesn't have this "
                + "yet:</b></div>" + DiffView.lines(body(before.before()), body(now.before()), true));
        meanwhile.component().setVisible(true);
        revalidate();
    }

    private static String body(KbPage p) {
        return p == null || p.getMarkdownBody() == null ? "" : p.getMarkdownBody();
    }

    private void say(String message) {
        header.setText(page(warning(message) + about(shown, null)));
        revalidate();
    }

    private void write() {
        writing = true;
        meanwhile.component().setVisible(false);
        text.setFont(KbTheme.monoFont());
        text.setText(outcome.after().getMarkdownBody());
        text.setCaretPosition(0);
        render();
        text.requestFocusInWindow();
    }

    private void stopWriting() {
        writing = false;
        update();
    }

    private void reject() {
        List<Proposal> some = waiting.getSelectedValuesList();
        if (some.isEmpty()) {
            some = List.of(shown);
        }
        Program program = host.program();
        String why = JOptionPane.showInputDialog(this, (some.size() == 1 ? "Reject \u201c" + some.get(0).title()
                + "\u201d?" : "Reject these " + some.size() + " proposals?")
                + "\n\nWhy? (You can leave this empty. The agent can read it.)", "Reject", JOptionPane.PLAIN_MESSAGE);
        if (why != null && Objects.equals(program, host.program())) {
            new Proposals(program).reject(some, why.strip());
        }
    }

    // ----------------------------------------------------------------

    private void onLink(HyperlinkEvent e) {
        String to = e.getDescription();
        if (e.getEventType() != HyperlinkEvent.EventType.ACTIVATED || to == null || !to.startsWith("kb://")) {
            return;
        }
        int slash = to.indexOf('/', "kb://".length());
        String target = slash < 0 ? "" : URLDecoder.decode(to.substring(slash + 1), StandardCharsets.UTF_8);
        KbReference.Type type = slash < 0 ? null : KbReference.typeOf(to.substring("kb://".length(), slash), target);
        if (type != null) {
            host.openReference(new KbReference(type, target, null));
        }
    }

    @Override
    public void updateUI() {
        super.updateUI();
        if (header != null) { // colors
            SwingUtilities.invokeLater(() -> {
                last = "";
                if (!writing) {
                    update();
                }
            });
        }
    }
}
