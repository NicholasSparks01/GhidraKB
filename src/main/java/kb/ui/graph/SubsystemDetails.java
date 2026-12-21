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

import ghidra.program.model.address.Address;
import kb.subsystem.Subsystem;
import kb.subsystem.Subsystem.Member;
import kb.subsystem.Subsystem.MemberKind;
import kb.subsystem.SubsystemAnalysis;
import kb.subsystem.SubsystemAnalysis.Group;
import kb.subsystem.SubsystemAnalysis.Item;
import kb.subsystem.SubsystemAnalysis.Link;
import kb.subsystem.SubsystemAnalysis.Suggestion;
import kb.subsystem.SubsystemAnalysis.Use;

import java.util.ArrayList;
import java.util.List;

/**
 * HTML for the panel beside the Subsystem Map. Link actions: {@code new},
 * {@code edit}, {@code add}, {@code page} (each about the subsystem shown),
 * {@code subsystem} (id), {@code link} (from id, space, to id),
 * {@code function} (address), {@code datatype} (path), {@code join} (the
 * address of a function to add) and {@code remove} (a member's number).
 */
public final class SubsystemDetails {

    private SubsystemDetails() {
    }

    /** "12 functions, 3 types". */
    public static String counts(Group g) {
        int functions = g.subsystem().count(MemberKind.FUNCTION);
        int types = g.subsystem().count(MemberKind.DATATYPE);
        List<String> parts = new ArrayList<>();
        if (functions > 0 || types == 0) {
            parts.add(some(functions, "function"));
        }
        if (types > 0) {
            parts.add(some(types, "type"));
        }
        return String.join(", ", parts);
    }

    /** "5 calls, 2 types". */
    public static String counts(Link l) {
        List<String> parts = new ArrayList<>();
        if (l.calls() > 0) {
            parts.add(some(l.calls(), "call"));
        }
        if (l.types() > 0) {
            parts.add(some(l.types(), "type use"));
        }
        return String.join(", ", parts);
    }

    private static String some(int n, String what) {
        return n + " " + what + (n == 1 ? "" : "s");
    }

    /** With nothing selected. */
    public static String overview(SubsystemAnalysis map) {
        StringBuilder h = new StringBuilder("<div class='title'>Subsystem Map</div>");
        int grouped = map.functions() - map.unassigned();
        h.append("<div class='muted'>").append(some(map.groups().size(), "subsystem")).append(". ")
                .append(String.format("%,d of %,d functions grouped", grouped, map.functions())).append(".</div>");
        h.append("<div class='actions'>").append(KbHtml.link("new", "", "New subsystem\u2026")).append("</div>");
        h.append("<div class='hint'>Click a box or an arrow for details. Drag boxes to arrange them, and "
                + "functions or types from one box to another. Filled marks have a page.</div>");
        if (!map.groups().isEmpty()) {
            h.append(KbHtml.heading("Subsystems"));
            for (Group g : map.groups()) {
                h.append("<div class='row'>").append(KbHtml.link("subsystem", g.subsystem().id(), g.subsystem().name()))
                        .append(" <span class='muted'>").append(counts(g)).append("</span></div>");
            }
        }
        return h.toString();
    }

    public static String subsystem(SubsystemAnalysis map, Group g, boolean hasPage) {
        Subsystem s = g.subsystem();
        StringBuilder h = new StringBuilder();
        h.append("<div class='title'>").append(KbHtml.esc(s.name())).append("</div>");
        h.append("<div class='muted'>").append(counts(g));
        if (!g.items().isEmpty()) {
            h.append(", ").append(g.documented()).append(" with a page");
        }
        h.append("</div>");
        if (!s.description().isBlank()) {
            h.append("<div class='actions'>").append(KbHtml.esc(s.description()).replace("\n", "<br>"))
                    .append("</div>");
        }
        h.append("<div class='actions'>").append(KbHtml.link("add", "", "Add functions or types\u2026")).append("<br>")
                .append(KbHtml.link("page", "", hasPage ? "Open its page" : "Write a page about it")).append("<br>")
                .append(KbHtml.link("edit", "", "Edit name, description and color\u2026")).append("</div>");

        links(h, "Depends on", map, s.id(), true);
        links(h, "Used by", map, s.id(), false);

        if (!g.suggestions().isEmpty()) {
            h.append(KbHtml.heading("May belong here"));
            for (Suggestion f : g.suggestions()) {
                h.append("<div class='row'>").append(function(f.name(), f.entry())).append(" ")
                        .append(KbHtml.link("join", f.entry().toString(), "+ Add")).append(" <span class='muted'>")
                        .append(f.links() == 1 ? "tied to 1 member" : "tied to " + f.links() + " members")
                        .append("</span></div>");
            }
        }
        if (!g.items().isEmpty()) {
            h.append(KbHtml.heading("Members"));
            for (Item i : g.items()) {
                h.append("<div class='row'>");
                if (i.missing()) {
                    h.append("<span class='error'>").append(KbHtml.esc(i.name())).append(" is no longer in the program")
                            .append("</span>");
                } else {
                    h.append(i.address() != null ? function(i.name(), i.address())
                            : type(i.name(), i.member().target()));
                }
                h.append(" ").append(KbHtml.link("remove", Integer.toString(indexOf(s, i.member())), "Remove"))
                        .append("</div>");
            }
        }
        return h.toString();
    }

    public static String link(SubsystemAnalysis map, Link l) {
        Subsystem from = map.group(l.fromId()).subsystem();
        Subsystem to = map.group(l.toId()).subsystem();
        StringBuilder h = new StringBuilder();
        h.append("<div class='title'>").append(KbHtml.esc(from.name())).append(" \u2192 ").append(KbHtml.esc(to.name()))
                .append("</div>");
        h.append("<div class='muted'>").append(counts(l)).append("</div>");
        h.append("<div class='actions'>").append(KbHtml.link("subsystem", from.id(), "Show " + from.name()))
                .append("<br>").append(KbHtml.link("subsystem", to.id(), "Show " + to.name())).append("</div>");
        uses(h, "Calls", l.uses().stream().filter(Use::call).toList(), " calls ");
        uses(h, "Data types used", l.uses().stream().filter(u -> !u.call()).toList(), " uses ");
        return h.toString();
    }

    private static void uses(StringBuilder h, String title, List<Use> uses, String verb) {
        if (uses.isEmpty()) {
            return;
        }
        h.append(KbHtml.heading(title));
        int limit = 200;
        for (Use u : uses.subList(0, Math.min(limit, uses.size()))) {
            h.append("<div class='row'>").append(function(u.from(), u.at())).append(verb)
                    .append(KbHtml.esc(u.to())).append("</div>");
        }
        if (uses.size() > limit) {
            h.append("<div class='muted'>and ").append(uses.size() - limit).append(" more</div>");
        }
    }

    private static void links(StringBuilder h, String title, SubsystemAnalysis map, String id, boolean outgoing) {
        List<Link> mine = map.links().stream().filter(l -> (outgoing ? l.fromId() : l.toId()).equals(id)).toList();
        if (mine.isEmpty()) {
            return;
        }
        h.append(KbHtml.heading(title));
        for (Link l : mine) {
            Subsystem other = map.group(outgoing ? l.toId() : l.fromId()).subsystem();
            h.append("<div class='row'>").append(KbHtml.link("link", l.fromId() + " " + l.toId(), other.name()))
                    .append(" <span class='muted'>").append(counts(l)).append("</span></div>");
        }
    }

    private static int indexOf(Subsystem s, Member member) {
        for (int i = 0; i < s.members().size(); i++) {
            if (s.members().get(i).sameAs(member)) {
                return i;
            }
        }
        return -1;
    }

    private static String function(String name, Address at) {
        return "<a class='kb-function' href=\"function:" + KbHtml.enc(at.toString()) + "\">" + KbHtml.esc(name)
                + "</a>";
    }

    private static String type(String name, String path) {
        return "<a class='kb-datatype' href=\"datatype:" + KbHtml.enc(path) + "\">" + KbHtml.esc(name) + "</a>";
    }
}
