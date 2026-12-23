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
package kb.proposals;

import ghidra.framework.model.DomainFile;
import ghidra.framework.model.DomainObject;
import ghidra.framework.options.Options;
import ghidra.program.model.listing.Program;
import ghidra.program.model.listing.ProgramUserData;
import ghidra.util.Msg;
import ghidra.util.exception.CancelledException;
import ghidra.util.task.TaskMonitor;
import kb.PageService;
import kb.model.KbPage;
import kb.proposals.Proposal.Kind;
import kb.proposals.Proposal.State;
import kb.subsystem.Subsystem;
import kb.subsystem.SubsystemService;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.UnaryOperator;

/**
 * What AI agents have proposed for a program, and accepting it. Nothing here
 * changes the program except {@link #accept}, which only the review window calls.
 *
 * <p>They're in Ghidra's private data for the program, not in the program: from
 * there, a proposal that arrives while someone works would be the next thing they
 * undo, and would empty their redo list. So they stay with one person until
 * they're accepted, and there are none while a shared program isn't checked out.
 *
 * <p>Safe from any thread.
 */
public final class Proposals {

    /** How many can wait at a time. */
    public static final int MOST_WAITING = 50;
    public static final int MOST_CHARACTERS = 100_000;
    static final int DECIDED_KEPT = 100;

    private static final String CATEGORY = "Knowledge Base Proposals";
    private static final String KEY_PREFIX = "kb.proposal.";

    // One for all programs: it's only held for a moment.
    private static final Object LOCK = new Object();
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    /** Says why a proposal wasn't taken, in words the agent can act on. */
    public static final class Refused extends Exception {
        Refused(String message) {
            super(message);
        }
    }

    private final Program program;

    public Proposals(Program program) {
        this.program = program;
    }

    /** @param listener run when there's another, or one is decided on; on
     *         whatever thread that happens */
    public static void addListener(Runnable listener) {
        LISTENERS.add(listener);
    }

    public static void removeListener(Runnable listener) {
        LISTENERS.remove(listener);
    }

    /** Those waiting, oldest first; then the others, the last decided first. */
    public List<Proposal> all() {
        List<Proposal> result = new ArrayList<>();
        synchronized (LOCK) {
            Options options = options();
            for (String name : options.getOptionNames()) {
                Proposal p = name.startsWith(KEY_PREFIX) ? Proposal.fromJson(name.substring(KEY_PREFIX.length()),
                        options.getString(name, "")) : null;
                if (p != null) {
                    result.add(p);
                }
            }
        }
        result.sort(Comparator.comparing(Proposal::isWaiting).reversed()
                .thenComparingLong(p -> p.isWaiting() ? p.at() : -p.decidedAt()).thenComparing(Proposal::id));
        return result;
    }

    public List<Proposal> waiting() {
        return all().stream().filter(Proposal::isWaiting).toList();
    }

    /** Null if there's none with this id. */
    public Proposal find(String id) {
        return all().stream().filter(p -> p.id().equals(id)).findFirst().orElse(null);
    }

    /** Why the program can't take changes; null if it can. */
    public String closed() {
        DomainFile file = program.getDomainFile();
        // One that was never saved can't be saved to its file either, but isn't
        // from a project. (What's open read-only has no real file: exists() is
        // no help.)
        boolean unsaved = file == null || !file.exists() && file.getProjectLocator() == null;
        return program.isChangeable() && (unsaved || program.canSave()) ? null : program.getName()
                + " is open read-only, so nothing can be proposed or accepted. If it's a shared program, it has to be "
                + "checked out first.";
    }

    /** Puts it up for review.
     *
     * @return it, or the one like it that's waiting already */
    public Proposal add(Proposal p) throws Refused {
        String closed = closed();
        if (closed != null) {
            throw new Refused(closed);
        }
        if (p.length() > MOST_CHARACTERS) {
            throw new Refused("That's more than " + MOST_CHARACTERS + " characters. Split it up.");
        }
        synchronized (LOCK) {
            List<Proposal> waiting = waiting();
            for (Proposal w : waiting) {
                if (w.sameAs(p)) {
                    return w;
                }
            }
            if (waiting.size() >= MOST_WAITING) {
                throw new Refused(MOST_WAITING + " proposals are waiting already. Let the person decide on some first.");
            }
            Outcome now = check(p);
            if (!now.fits() && !now.later()) {
                throw new Refused(now.problem());
            }
            if (p.kind() == Kind.PAGE && waiting.stream().anyMatch(w -> w.kind() == Kind.PAGE
                    && w.title().equalsIgnoreCase(p.title()))) {
                throw new Refused("A page called \u201c" + p.title() + "\u201d is waiting already.");
            }
            store(List.of(p));
        }
        saved();
        return p;
    }

    /** What accepting it would do now. */
    public Outcome check(Proposal p) {
        return check(List.of(p), all()).get(0);
    }

    /** The same for several, in their order.
     *
     * @param all every proposal there is, see {@link #all} */
    public List<Outcome> check(List<Proposal> some, List<Proposal> all) {
        List<KbPage> pages = new PageService(program).loadAll();
        List<Subsystem> subsystems = new SubsystemService(program).loadAll();
        return some.stream().map(p -> Outcome.of(p, pages, subsystems, all)).toList();
    }

    /**
     * Makes the change, as one undo step.
     *
     * @param shown what the person was looking at: they get another look if
     *        it's no longer what would happen
     * @param text the text they made of it instead; null to take it as it is
     * @param reviewer who accepts it
     * @return null if it's done; otherwise what to show them now
     */
    public Outcome accept(Proposal proposal, Outcome shown, String text, String reviewer) {
        synchronized (LOCK) {
            Proposal p = find(proposal.id());
            if (p == null) {
                p = proposal.decided(State.WITHDRAWN, null);
            }
            Outcome now = check(p);
            if (!p.isWaiting() || !now.sameAs(shown) || closed() != null
                    || (text == null ? !now.fits() : !now.editable())) {
                return now;
            }
            boolean edited = text != null && !text.equals(now.after().getMarkdownBody());
            String author = reviewer + " via " + p.agent();
            if (p.kind() == Kind.SUBSYSTEM) {
                SubsystemService subsystems = new SubsystemService(program);
                if (now.groupBefore() == null) {
                    subsystems.create(now.groupAfter());
                } else {
                    subsystems.addMembers(now.groupBefore().id(), p.members());
                }
            } else {
                KbPage page = now.before() == null ? now.after() : Outcome.copy(now.before());
                String body = text == null ? now.after().getMarkdownBody() : text;
                PageService pages = new PageService(program);
                if (now.before() == null) {
                    page.setMarkdownBody(body);
                    page.setCreatedAt(System.currentTimeMillis());
                    page.touch(author);
                    pages.addPage(page);
                } else {
                    pages.setTextAndTags(page, body, now.after().getTags(), author, "Accept agent's proposal");
                }
            }
            store(List.of(p.decided(edited ? State.EDITED : State.ACCEPTED, null)));
        }
        saved();
        return null;
    }

    public void reject(Collection<Proposal> some, String why) {
        change(some, p -> p.isWaiting() ? p.decided(State.REJECTED, why) : p);
    }

    /** Puts one back that was decided on. If it was accepted, that isn't undone. */
    public void reopen(Proposal proposal) {
        change(List.of(proposal), p -> p.isWaiting() || p.state() == State.WITHDRAWN ? p
                : p.decided(State.WAITING, null));
    }

    /** The agent takes it back. */
    public void withdraw(Proposal proposal) {
        change(List.of(proposal), p -> p.isWaiting() ? p.decided(State.WITHDRAWN, null) : p);
    }

    private void change(Collection<Proposal> some, UnaryOperator<Proposal> how) {
        synchronized (LOCK) {
            List<Proposal> changed = new ArrayList<>();
            for (Proposal p : some) {
                Proposal now = find(p.id());
                Proposal after = now == null ? null : how.apply(now);
                if (after != now) {
                    changed.add(after);
                }
            }
            if (changed.isEmpty()) {
                return;
            }
            store(changed);
        }
        saved();
    }

    // ----------------------------------------------------------------

    private Options options() {
        return program.getProgramUserData().getOptions(CATEGORY);
    }

    private void store(List<Proposal> some) {
        ProgramUserData data = program.getProgramUserData();
        int tx = data.startTransaction();
        try {
            Options options = options();
            some.forEach(p -> options.setString(KEY_PREFIX + p.id(), p.toJson()));
            List<Proposal> decided = all().stream().filter(p -> !p.isWaiting()).toList();
            decided.stream().skip(DECIDED_KEPT).forEach(p -> options.removeOption(KEY_PREFIX + p.id()));
        } finally {
            data.endTransaction(tx);
        }
    }

    /** Writes them to disk, which Ghidra otherwise only does when the program
     *  is saved or closed, and tells whoever listens. */
    private void saved() {
        if (program.getProgramUserData() instanceof DomainObject data) {
            try {
                data.save("", TaskMonitor.DUMMY);
            } catch (IOException | CancelledException | RuntimeException e) {
                Msg.warn(this, "Knowledge Base: proposals couldn't be written yet; Ghidra tries again when the program "
                        + "is closed", e);
            }
        }
        LISTENERS.forEach(Runnable::run);
    }
}
