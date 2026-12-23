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

import kb.model.KbPage;
import kb.model.PageLinks;
import kb.model.PageStatus;
import kb.model.UserTemplates;
import kb.proposals.Proposal.Edit;
import kb.proposals.Proposal.Kind;
import kb.proposals.Proposal.State;
import kb.storage.KbPageCodec;
import kb.subsystem.Subsystem;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * What accepting a proposal would do right now. Worked out when it's shown and
 * again when it's accepted, as the page can have changed since.
 *
 * @param before the page as it is; null for a new one, or one that's gone
 * @param after the page as it would be; null if it's about a subsystem
 * @param groupBefore the subsystem as it is; null for a new one
 * @param groupAfter the subsystem as it would be; null if it's about a page
 * @param problem why it can't be accepted like this; null if it can
 * @param editable whether a person can put it right by editing the text
 * @param later whether only another proposal is in the way: the page it goes under
 * @param note something to know before accepting it; or null
 */
public record Outcome(KbPage before, KbPage after, Subsystem groupBefore, Subsystem groupAfter, String problem,
        boolean editable, boolean later, String note) {

    public boolean fits() {
        return problem == null;
    }

    /** Whether someone who saw the other one has seen this. */
    boolean sameAs(Outcome o) {
        return Objects.equals(problem, o.problem) && same(before, o.before) && same(after, o.after)
                && same(groupBefore, o.groupBefore) && same(groupAfter, o.groupAfter);
    }

    static boolean same(KbPage a, KbPage b) {
        return a == b || a != null && b != null && a.getTitle().equals(b.getTitle()) && a.getTags().equals(b.getTags())
                && body(a).equals(body(b)) && parent(a).equals(parent(b));
    }

    private static boolean same(Subsystem a, Subsystem b) {
        return a == b || a != null && b != null && a.name().equals(b.name())
                && a.description().equals(b.description()) && a.members().equals(b.members());
    }

    /** @param stored every page there is, templates too
     *  @param proposals every proposal: a new page's parent can be another one */
    static Outcome of(Proposal p, List<KbPage> stored, List<Subsystem> subsystems, List<Proposal> proposals) {
        if (p.state() == State.WITHDRAWN) {
            return new Outcome(null, null, null, null, "The agent took this back.", false, false,
                    null);
        }
        List<KbPage> pages = UserTemplates.split(stored).pages();
        return switch (p.kind()) {
            case PAGE -> page(p, pages, proposals);
            case EDIT -> edit(p, pages);
            case SUBSYSTEM -> subsystem(p, subsystems);
        };
    }

    private static Outcome page(Proposal p, List<KbPage> pages, List<Proposal> proposals) {
        KbPage after = new KbPage(p.title(), "", p.agent());
        after.setId(p.target());
        after.setMarkdownBody(p.text());
        after.setTags(tags(p, List.of()));
        String problem = null;
        String note = null;
        boolean later = false;
        if (!p.parent().isEmpty()) {
            Proposal above = proposals.stream().filter(x -> x.kind() == Kind.PAGE && x.target().equals(p.parent()))
                    .findFirst().orElse(null);
            if (pages.stream().anyMatch(x -> x.getId().equals(p.parent()))) {
                after.setParentId(p.parent());
            } else if (above != null && above.isWaiting()) {
                problem = "It goes under \u201c" + above.title() + "\u201d, which is waiting too. Decide on that one first.";
                later = true;
            } else {
                note = "The page it was to go under isn't there, so it goes to the top.";
            }
        }
        if (pages.stream().anyMatch(x -> x.getId().equals(p.target()))) {
            problem = "This page has been added already.";
            later = false;
        } else if (PageLinks.findByRef(pages, p.title()) != null) {
            problem = "There's a page called \u201c" + p.title() + "\u201d already.";
            later = false;
        }
        KbPageCodec.extractReferences(after);
        return new Outcome(null, after, null, null, problem, problem == null, later, note);
    }

    private static Outcome edit(Proposal p, List<KbPage> pages) {
        KbPage before = pages.stream().filter(x -> x.getId().equals(p.target())).findFirst().orElse(null);
        if (before == null) {
            return new Outcome(null, null, null, null, "The page \u201c" + p.title() + "\u201d isn't there any more.",
                    false, false, null);
        }
        KbPage after = copy(before);
        after.setTags(tags(p, before.getTags()));
        String text = body(before);
        String problem = null;
        for (Edit e : p.edits()) {
            int found = count(text, e.find());
            if (found == 1) {
                text = text.replace(e.find(), e.replace());
            } else if (problem == null) {
                problem = (found == 0 ? "The page doesn't have this text any more: "
                        : "The page has this text more than once: ") + "\u201c" + shortened(e.find()) + "\u201d";
            }
        }
        if (!p.text().isBlank()) {
            text = text.isBlank() ? p.text() : text.stripTrailing() + "\n\n" + p.text();
        }
        after.setMarkdownBody(text);
        KbPageCodec.extractReferences(after);
        if (problem == null && same(before, after)) {
            problem = "The page is like this already.";
        }
        return new Outcome(before, after, null, null, problem, true, false, null);
    }

    private static Outcome subsystem(Proposal p, List<Subsystem> subsystems) {
        Subsystem before = subsystems.stream().filter(s -> s.id().equals(p.target())).findFirst()
                .orElseGet(() -> subsystems.stream().filter(s -> s.name().equalsIgnoreCase(p.title())).findFirst()
                        .orElse(null));
        Subsystem after = (before != null ? before : new Subsystem(p.target(), p.title(), p.text(),
                subsystems.size(), "", null, List.of())).adding(p.members());
        String problem = before != null && after.equals(before) ? "The subsystem has all of these already." : null;
        return new Outcome(null, null, before, after, problem, false, false, null);
    }

    private static List<String> tags(Proposal p, List<String> now) {
        List<String> tags = new ArrayList<>(now);
        tags.removeIf(t -> p.removeTags().stream().anyMatch(t.trim()::equalsIgnoreCase));
        for (String t : p.addTags()) {
            if (tags.stream().noneMatch(t::equalsIgnoreCase)) {
                tags.add(t);
            }
        }
        return p.status().isEmpty() ? tags : PageStatus.withStatus(tags, p.status());
    }

    static KbPage copy(KbPage page) {
        KbPage copy = new KbPage();
        copy.setId(page.getId());
        KbPageCodec.decode(copy, KbPageCodec.encode(page));
        return copy;
    }

    private static int count(String text, String part) {
        int n = 0;
        for (int i = text.indexOf(part); i >= 0 && n < 2; i = text.indexOf(part, i + 1)) {
            n++;
        }
        return n;
    }

    private static String shortened(String s) {
        String line = s.strip().replaceAll("\\s+", " ");
        return line.length() > 80 ? line.substring(0, 80) + "\u2026" : line;
    }

    private static String body(KbPage p) {
        return p.getMarkdownBody() == null ? "" : p.getMarkdownBody();
    }

    private static String parent(KbPage p) {
        return p.getParentId() == null ? "" : p.getParentId();
    }
}
