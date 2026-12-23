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
package kb.mcp;

import ghidra.program.model.address.Address;
import ghidra.program.model.data.DataType;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Program;
import kb.discovery.DiscoveryService;
import kb.mcp.KbTools.Known;
import kb.mcp.TextTool.Arguments;
import kb.mcp.TextTool.Parameter;
import kb.mcp.TextTool.Problem;
import kb.model.KbPage;
import kb.model.KbReference;
import kb.model.PageLinks;
import kb.model.PageStatus;
import kb.proposals.Outcome;
import kb.proposals.Proposal;
import kb.proposals.Proposal.Kind;
import kb.proposals.Proposals;
import kb.storage.KbTargets;
import kb.storage.LinkChecker;
import kb.subsystem.MemberTargets;
import kb.subsystem.Subsystem;
import kb.subsystem.Subsystem.Member;
import kb.subsystem.SubsystemService;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/** How an agent proposes changes. None of these makes one, and none accepts one:
 *  that's only in the review window. */
final class ProposeTools {

    private static final int LONGEST_TITLE = 200;
    private static final int LONGEST_REASON = 2000;
    private static final int MOST_LISTED = 100;

    private static final Parameter REASON = Parameter.needed("reason", "Why, in a sentence or two, for the person who "
            + "decides");
    private static final Parameter EVIDENCE = Parameter.list("evidence", "Where to look to check it: names or addresses "
            + "of functions, other addresses, symbols, or data types. Each has to exist.");
    private static final Parameter STATUS = Parameter.text("status", "The page's status, such as: In progress, Needs "
            + "review, Done");

    private final KbTools tools;
    private final BooleanSupplier allowed;

    ProposeTools(KbTools tools, BooleanSupplier allowed) {
        this.tools = tools;
        this.allowed = allowed;
    }

    List<McpProtocol.Tool> all() {
        return List.of(
                tool("kb_propose_page", "Propose a page",
                        "Proposes a new page. It's added once the person accepts it. First check with kb_search or "
                                + "kb_about whether there's a page about this already; if so, use kb_propose_edit.",
                        List.of(Parameter.needed("title", "Not the title of another page"),
                                Parameter.needed("text", "The page, as markdown. Link what it's about, such as "
                                        + "[[function:parse_header]] or [[datatype:/FwHeader]]."), REASON,
                                Parameter.text("parent", "The page it goes under, by title or id: one there is, or one "
                                        + "you proposed. Leave it out for the top."),
                                Parameter.list("tags", "Tags, without #"), STATUS, EVIDENCE, KbTools.PROGRAM),
                        ProposeTools::page, false),
                tool("kb_propose_edit", "Propose an edit",
                        "Proposes changes to a page: its text, tags or status. They're made once the person accepts "
                                + "them. Read the page with kb_read_page first.",
                        List.of(Parameter.needed("page", "Its title or id"), REASON,
                                Parameter.edits("edits", "What to replace. \"find\" is text from the page, exactly as "
                                        + "it is there and long enough to be in it only once; \"replace\" is what "
                                        + "goes there instead."),
                                Parameter.text("append", "Markdown to add at the end of the page"),
                                Parameter.list("add_tags", "Tags to add, without #"),
                                Parameter.list("remove_tags", "Tags to take away"), STATUS, EVIDENCE,
                                KbTools.PROGRAM),
                        ProposeTools::edit, false),
                tool("kb_propose_subsystem", "Propose a subsystem",
                        "Proposes a new subsystem, or functions and data types to add to one there is. kb_subsystems "
                                + "says which there are.",
                        List.of(Parameter.needed("name", "The subsystem's name; one that isn't there yet is new"),
                                REASON, Parameter.text("description", "What a new one is for"),
                                Parameter.list("add", "What belongs to it: names or addresses of functions, and names "
                                        + "or paths of data types"), EVIDENCE, KbTools.PROGRAM),
                        ProposeTools::subsystem, false),
                tool("kb_proposals", "What came of the proposals",
                        "The proposals for this program: which are waiting for the person, and which were accepted or "
                                + "rejected, and why. Look here before proposing something again.",
                        List.of(KbTools.PROGRAM), ProposeTools::list, true),
                tool("kb_withdraw", "Take a proposal back",
                        "Takes back a proposal that's still waiting, for example because it turned out to be wrong.",
                        List.of(Parameter.needed("proposal", "Its id"), KbTools.PROGRAM), ProposeTools::withdraw,
                        false));
    }

    private interface Work {
        String run(Known k, Arguments a) throws Problem;
    }

    private McpProtocol.Tool tool(String name, String title, String description, List<Parameter> parameters,
            Work work, boolean reads) {
        return new TextTool(name, title, description, parameters, a -> {
            if (!allowed.getAsBoolean()) {
                throw new Problem("The person has turned proposing off in Ghidra (AI Agent Access). Reading still "
                        + "works.");
            }
            return tools.with(a, k -> work.run(k, a));
        }, reads, allowed);
    }

    // ----------------------------------------------------------------

    private static String page(Known k, Arguments a) throws Problem {
        String title = line(a.text("title"));
        if (title.length() > LONGEST_TITLE) {
            throw new Problem("The title is longer than " + LONGEST_TITLE + " characters.");
        }
        KbPage same = PageLinks.findByRef(k.pages, title);
        if (same != null) {
            throw new Problem("There's a page " + k.name(same) + " already. Read it with kb_read_page, and propose "
                    + "what it's missing with kb_propose_edit.");
        }
        return add(k, Proposal.page(a.client, reason(a), evidence(k, a), title, parent(k, a.text("parent")),
                a.raw("text").strip() + "\n", tags(a, "tags"), status(a)), "");
    }

    /** The id of a page, or of one that's been proposed. */
    private static String parent(Known k, String wanted) throws Problem {
        if (wanted == null) {
            return "";
        }
        if (PageLinks.findByRef(k.pages, wanted) == null) {
            for (Proposal p : new Proposals(k.program).waiting()) {
                if (p.kind() == Kind.PAGE && (p.title().equalsIgnoreCase(wanted) || p.id().equals(wanted))) {
                    return p.target();
                }
            }
        }
        return k.page(wanted).getId();
    }

    private static String edit(Known k, Arguments a) throws Problem {
        KbPage page = k.page(a.text("page"));
        List<Proposal.Edit> edits = a.edits("edits");
        if (edits.stream().anyMatch(e -> e.find().isBlank())) {
            throw new Problem("\"find\" is empty. To add something at the end, use append.");
        }
        List<String> add = tags(a, "add_tags");
        List<String> remove = tags(a, "remove_tags");
        String append = a.raw("append").strip();
        if (edits.isEmpty() && append.isEmpty() && add.isEmpty() && remove.isEmpty() && a.text("status") == null) {
            throw new Problem("That changes nothing. Give at least one of edits, append, add_tags, remove_tags and "
                    + "status.");
        }
        return add(k, Proposal.edit(a.client, reason(a), evidence(k, a), page.getId(), page.getTitle(), edits,
                append.isEmpty() ? "" : append + "\n", add, remove, status(a)),
                edits.isEmpty() ? "" : " Compare it with kb_read_page: \"find\" has to be exactly what's there, and "
                        + "only once.");
    }

    private static String subsystem(Known k, Arguments a) throws Problem {
        String name = line(a.text("name"));
        if (name.length() > LONGEST_TITLE) {
            throw new Problem("The name is longer than " + LONGEST_TITLE + " characters.");
        }
        Subsystem there = new SubsystemService(k.program).loadAll().stream().filter(s -> s.name().equalsIgnoreCase(name)
                || s.id().equals(name)).findFirst().orElse(null);
        String description = a.text("description");
        if (there != null && description != null) {
            throw new Problem("There's a subsystem \"" + there.name() + "\" already, and its description can't be "
                    + "changed from here. Leave the description out to add to it.");
        }
        List<Member> members = new ArrayList<>();
        for (String what : a.list("add")) {
            Function f = function(k.program, what);
            DataType type = f == null ? type(k.program, what) : null;
            if (f == null && type == null) {
                throw new Problem("There's no function or data type \"" + what + "\" in " + k.program.getName() + ".");
            }
            Member m = f != null ? MemberTargets.of(f) : MemberTargets.of(type);
            if (members.stream().noneMatch(m::sameAs)) {
                members.add(m);
            }
        }
        if (there != null && members.isEmpty()) {
            throw new Problem("There's a subsystem \"" + there.name() + "\" already. Say with \"add\" what belongs to it "
                    + "too.");
        }
        return add(k, Proposal.subsystem(a.client, reason(a), evidence(k, a), there == null ? null : there.id(),
                there == null ? name : there.name(), description, members), "");
    }

    private static String add(Known k, Proposal p, String advice) throws Problem {
        Proposals proposals = new Proposals(k.program);
        Proposal added;
        try {
            added = proposals.add(p);
        } catch (Proposals.Refused e) {
            throw new Problem(e.getMessage() + advice);
        }
        StringBuilder s = new StringBuilder(added.id().equals(p.id()) ? "Proposed" : "That was proposed already")
                .append(", as ").append(added.id()).append(": ").append(name(added)).append(".\n")
                .append("Nothing has changed yet: the person decides on it in Ghidra. kb_proposals says what came of "
                        + "it.\n");
        Outcome outcome = proposals.check(added);
        if (outcome.after() != null) {
            List<KbPage> pages = new ArrayList<>(k.pages);
            pages.add(outcome.after());
            LinkChecker checker = new LinkChecker(k.program, pages);
            List<String> dead = outcome.after().getReferences().stream().filter(checker)
                    .map(KbReference::toMarkdown).distinct().toList();
            if (!dead.isEmpty()) {
                s.append("The page then has links that lead nowhere: ").append(String.join(", ", dead)).append(".\n");
            }
        }
        return s.toString();
    }

    private static String list(Known k, Arguments a) {
        Proposals proposals = new Proposals(k.program);
        List<Proposal> all = proposals.all();
        if (all.isEmpty()) {
            String closed = proposals.closed();
            return "There are no proposals for " + k.program.getName() + "." + (closed == null ? "" : " " + closed);
        }
        List<Proposal> listed = all.subList(0, Math.min(MOST_LISTED, all.size()));
        List<Outcome> outcomes = proposals.check(listed, all);
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < listed.size(); i++) {
            Proposal p = listed.get(i);
            s.append("- ").append(p.id()).append(", ").append(name(p)).append(": ").append(switch (p.state()) {
                case WAITING -> "waiting";
                case ACCEPTED -> "accepted";
                case EDITED -> "accepted, after the person changed the text";
                case REJECTED -> p.note().isBlank() ? "rejected" : "rejected, because: " + line(p.note());
                case WITHDRAWN -> "taken back";
            });
            if (p.isWaiting()) {
                String problem = outcomes.get(i).problem();
                s.append(problem == null ? "" : ". " + problem);
            }
            s.append('\n');
        }
        return s.toString();
    }

    private static String withdraw(Known k, Arguments a) throws Problem {
        Proposals proposals = new Proposals(k.program);
        Proposal p = proposals.find(a.text("proposal"));
        if (p == null || !p.isWaiting()) {
            throw new Problem(p == null ? "There's no proposal \"" + a.text("proposal") + "\". kb_proposals lists them."
                    : "The person has decided on it already, or it was taken back.");
        }
        proposals.withdraw(p);
        return "Taken back: " + name(p) + ".";
    }

    // ----------------------------------------------------------------

    private static String name(Proposal p) {
        return switch (p.kind()) {
            case PAGE -> "new page";
            case EDIT -> "edit of";
            case SUBSYSTEM -> "subsystem";
        } + " \"" + p.title() + "\"";
    }

    private static String line(String s) {
        return s.replaceAll("[\\p{Cc}\\p{Cf}\\s]+", " ").strip();
    }

    private static String reason(Arguments a) throws Problem {
        String reason = a.text("reason");
        if (reason.length() > LONGEST_REASON) {
            throw new Problem("The reason is longer than " + LONGEST_REASON + " characters. What the page should say "
                    + "belongs in the page.");
        }
        return reason;
    }

    private static String status(Arguments a) throws Problem {
        String status = a.text("status");
        String slug = status == null ? "" : PageStatus.slug(status);
        if (status != null && slug.isEmpty()) {
            throw new Problem("\"" + status + "\" can't be a status.");
        }
        return slug;
    }

    private static List<String> tags(Arguments a, String argument) throws Problem {
        List<String> tags = new ArrayList<>();
        for (String given : a.list(argument)) {
            String tag = line(given.replaceFirst("^#+", ""));
            if (tag.isEmpty() || tag.contains(",") || tag.length() > 60) {
                throw new Problem("\"" + given + "\" can't be a tag: it has to be short, without commas.");
            }
            if (PageStatus.isStatusTag(tag)) {
                throw new Problem("\"" + given + "\" is a status. Use the argument status for it.");
            }
            tags.add(tag);
        }
        return tags;
    }

    /** As links to what's there now. */
    private static List<String> evidence(Known k, Arguments a) throws Problem {
        List<String> links = new ArrayList<>();
        for (String what : a.list("evidence")) {
            links.add("[[" + target(k.program, what) + "]]");
        }
        if (links.size() > 20) {
            throw new Problem("That's a lot of evidence. Name the 20 places that show it best.");
        }
        return links;
    }

    private static String target(Program p, String given) throws Problem {
        String what = bare(given);
        Function f = function(p, what);
        if (f != null) {
            // By name if that finds it: of two with the same name, only one.
            return "function:" + (f.equals(KbTargets.findFunction(p, f.getName())) ? f.getName() : f.getEntryPoint());
        }
        Address at = KbTargets.parseAddress(p, what);
        if (at != null && p.getMemory().contains(at)) {
            return "address:" + at;
        }
        if (!KbTargets.findSymbols(p, what).isEmpty()) {
            return "symbol:" + what;
        }
        DataType type = type(p, what);
        if (type != null) {
            return "datatype:" + type.getPathName();
        }
        throw new Problem("There's no function, address, symbol or data type \"" + given + "\" in " + p.getName()
                + ", so it can't be evidence.");
    }

    /** Without the brackets, if it was given as a link. */
    private static String bare(String given) {
        var m = KbReference.LINK.matcher(given);
        return m.matches() ? m.group(2).trim() : given;
    }

    private static Function function(Program p, String given) {
        Function f = KbTargets.findFunction(p, bare(given));
        Function real = f == null ? null : DiscoveryService.resolve(f);
        return real == null ? f : real;
    }

    private static DataType type(Program p, String given) {
        List<DataType> types = KbTools.types(p, bare(given));
        return types.isEmpty() ? null : types.get(0);
    }
}
