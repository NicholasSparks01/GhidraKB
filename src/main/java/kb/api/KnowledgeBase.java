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
package kb.api;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import ghidra.app.decompiler.DecompileOptions;
import ghidra.program.model.address.Address;
import ghidra.program.model.data.DataType;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Program;
import ghidra.util.exception.CancelledException;
import ghidra.util.task.TaskMonitor;
import kb.PageService;
import kb.embed.EmbedReader;
import kb.export.MarkdownReport;
import kb.export.ReportPages;
import kb.links.ReferenceCandidates;
import kb.mentions.MentionIndex;
import kb.mentions.MentionIndexBuilder;
import kb.model.KbPage;
import kb.model.KbReference;
import kb.model.PageLinks;
import kb.model.PageStatus;
import kb.model.UserTemplates;
import kb.storage.CurrentUser;
import kb.storage.KbTargets;
import kb.storage.PageHistory;
import kb.subsystem.MemberTargets;
import kb.subsystem.SubsystemService;
import kb.subsystem.Subsystem.Member;
import kb.ui.PageQuery;

/**
 * A program's Knowledge Base, for Ghidra scripts and headless use:
 *
 * <pre>
 * KnowledgeBase kb = KnowledgeBase.of(currentProgram);
 * Page page = kb.create("Boot", null, "Starts at " + kb.link(currentFunction) + ".");
 * kb.setStatus(page, "In progress");
 * for (Page p : kb.search("tag:crypto")) {
 *     println(p.title());
 * }
 * </pre>
 *
 * <p>Changes go into the program at once, and are saved when the program is. An
 * open Knowledge Base panel shows them. A script's changes are one undo step,
 * like everything it does; elsewhere, each call is one.
 *
 * <p>What one of these objects does to a page's text and tags is one version in
 * that page's history.
 *
 * <p>Methods that take a page work on the one stored now, whatever has changed
 * since it was read, and throw {@link IllegalArgumentException} if it's gone.
 */
public final class KnowledgeBase {

    private final Program program;
    private final String author;
    private final PageService service;
    private final String session = PageHistory.newSession();

    private MentionIndex mentions;
    private long mentionsAsOf;

    private KnowledgeBase(Program program, String author) {
        this.program = Objects.requireNonNull(program, "program");
        this.author = author;
        this.service = new PageService(program);
    }

    /** The Knowledge Base in this program. Changes are signed with the current
     *  user's name. */
    public static KnowledgeBase of(Program program) {
        return new KnowledgeBase(program, CurrentUser.get());
    }

    /** The same, with changes signed with another name, such as the script's. */
    public KnowledgeBase signedAs(String name) {
        return new KnowledgeBase(program, line(name, "name"));
    }

    // -- reading

    /** Every page, in the order the panel lists them: each before those under
     *  it. Templates aren't included. */
    public List<Page> pages() {
        return ordered(stored());
    }

    /** The page with this title (in any case) or id; null if there's none. */
    public Page page(String titleOrId) {
        KbPage found = PageLinks.findByRef(stored(), titleOrId);
        return found == null ? null : new Page(found);
    }

    /** The pages right under this one; those at the top for null. */
    public List<Page> children(Page parent) {
        String id = parent == null ? null : parent.id();
        return pages().stream().filter(p -> Objects.equals(p.parentId(), id)).toList();
    }

    /** What the panel's search box finds: words in the title, text or tags,
     *  and {@code tag:name} and {@code status:name}. */
    public List<Page> search(String query) {
        PageQuery q = PageQuery.parse(query);
        return ordered(stored()).stream().filter(p -> q.matches(p.title(), p.text(), p.tags())).toList();
    }

    /** The pages with a link to this one. */
    public List<Page> pagesLinkingTo(Page page) {
        List<KbPage> all = stored();
        return PageLinks.backlinksTo(find(all, page), all).stream().map(Page::new).toList();
    }

    /** The pages with a link to this function. */
    public List<Page> pagesAbout(Function function) {
        return mentions().marksAt(function.getEntryPoint()).stream().filter(MentionIndex.Mark::function)
                .map(m -> new Page(m.page())).toList();
    }

    /** The pages the panel lists under "Mentioned here" at this address: with a
     *  link to it, its function or something in that, or its data type. */
    public List<Page> pagesAbout(Address address) {
        MentionIndexBuilder.Cursor c = MentionIndexBuilder.describe(program, address);
        return mentions().find(address, c.functionBody(), c.dataTypePaths()).stream()
                .map(m -> new Page(m.page())).toList();
    }

    /** The pages with a link to this data type. */
    public List<Page> pagesAbout(DataType type) {
        String path = type.getPathName();
        return stored().stream().filter(p -> p.getReferences().stream().anyMatch(
                r -> r.getType() == KbReference.Type.DATATYPE && path.equals(r.getTarget().trim())))
                .map(Page::new).toList();
    }

    /** All pages as one markdown document that can be read without Ghidra,
     *  like Export Report makes. */
    public String report(TaskMonitor monitor) throws CancelledException {
        List<KbPage> all = stored();
        DecompileOptions options = new DecompileOptions();
        options.grabFromProgram(program);
        try (EmbedReader embeds = new EmbedReader(program, options)) {
            return new MarkdownReport(program, ReportPages.select(all, new ReportPages.Selection(null, null, null)),
                    all, PageStatus.Workflow.parse(null), embeds, monitor)
                            .write(new MarkdownReport.Header("Knowledge Base", "", LocalDate.now()));
        }
    }

    // -- links to put in a page's text

    /** A link to a function, such as {@code [[function:main]]}. */
    public String link(Function function) {
        return ReferenceCandidates.functionLink(program, function).toMarkdown();
    }

    public String link(Address address) {
        return new KbReference(KbReference.Type.ADDRESS, address.toString(), null).toMarkdown();
    }

    public String link(DataType type) {
        return new KbReference(KbReference.Type.DATATYPE, type.getPathName(), type.getName()).toMarkdown();
    }

    public String link(Page page) {
        List<KbPage> all = stored();
        KbPage p = find(all, page);
        KbPage titled = PageLinks.findByRef(all, p.getTitle());
        boolean byTitle = titled == p && !p.getTitle().matches(".*[|\\]\\[].*");
        return new KbReference(KbReference.Type.PAGE, byTitle ? p.getTitle() : p.getId(),
                byTitle ? null : p.getTitle().replaceAll("[|\\]\\[]", " ")).toMarkdown();
    }

    // -- changing pages

    /** @param parent the page to put it under; null for the top
     *  @param text its markdown */
    public Page create(String title, Page parent, String text, String... tags) {
        String under = parent == null ? null : find(stored(), parent).getId();
        return new Page(service.createPage(line(title, "title"), under, author, normal(text), tags(List.of(tags))));
    }

    /** Replaces the page's text. */
    public Page setText(Page page, String text) {
        KbPage p = find(stored(), page);
        String now = normal(text);
        if (!now.equals(p.getMarkdownBody())) {
            service.saveBody(p, now, author, session);
        }
        return new Page(p);
    }

    /** Adds a paragraph at the end of the page. */
    public Page append(Page page, String text) {
        String before = new Page(find(stored(), page)).text().stripTrailing();
        return setText(page, before.isEmpty() ? text : before + "\n\n" + text);
    }

    /** Replaces the page's tags, its status among them. */
    public Page setTags(Page page, List<String> tags) {
        KbPage p = find(stored(), page);
        List<String> now = tags(tags);
        if (!now.equals(p.getTags())) {
            service.setTags(p, now, author, session);
        }
        return new Page(p);
    }

    public Page addTag(Page page, String tag) {
        List<String> tags = new ArrayList<>(find(stored(), page).getTags());
        if (tags.stream().noneMatch(tag.trim()::equalsIgnoreCase)) {
            tags.add(tag);
        }
        return setTags(page, tags);
    }

    public Page removeTag(Page page, String tag) {
        return setTags(page, find(stored(), page).getTags().stream()
                .filter(t -> !t.trim().equalsIgnoreCase(tag.trim())).toList());
    }

    /** @param status such as "In progress"; null for none */
    public Page setStatus(Page page, String status) {
        return setTags(page, PageStatus.withStatus(find(stored(), page).getTags(),
                status == null ? null : PageStatus.slug(status)));
    }

    /** Renames the page, and changes the links to it to match. */
    public Page rename(Page page, String title) {
        List<KbPage> all = service.loadAll(); // templates have links too
        KbPage p = find(all, page);
        String now = line(title, "title");
        if (!now.equals(p.getTitle())) {
            service.rename(p, now, author, all);
        }
        return new Page(p);
    }

    /** Puts the page last under another.
     *
     * @param parent null for the top */
    public Page move(Page page, Page parent) {
        List<KbPage> all = stored();
        KbPage p = find(all, page);
        KbPage under = parent == null ? null : find(all, parent);
        if (!service.canMove(p, under, all)) {
            throw new IllegalArgumentException("\"" + p.getTitle() + "\" can't go under itself or a page below it");
        }
        service.move(p, under, -1, all);
        return new Page(p);
    }

    /** Deletes the page and those under it, with their history. */
    public void delete(Page page) {
        List<KbPage> all = stored();
        service.deleteAll(PageService.subtree(find(all, page), all));
    }

    /** The page's versions, newest first; the first is usually the page as it
     *  is now. */
    public List<PageVersion> history(Page page) {
        return service.history(page.id()).stream().map(PageVersion::new).toList();
    }

    /** Gives a page back the text and tags it had. What it has now stays in its
     *  history. */
    public Page restore(Page page, PageVersion version) {
        if (!version.page().equals(page)) {
            throw new IllegalArgumentException("That's a version of another page");
        }
        KbPage p = find(stored(), page);
        service.restore(p, version.version, author);
        return new Page(p);
    }

    // -- subsystems

    /** Every subsystem, by name. */
    public List<Subsystem> subsystems() {
        return new SubsystemService(program).loadAll().stream().map(s -> new Subsystem(program, s)).toList();
    }

    /** The subsystem with this name (in any case) or id; null if there's none. */
    public Subsystem subsystem(String nameOrId) {
        return subsystems().stream().filter(s -> s.id().equals(nameOrId) || s.name().equalsIgnoreCase(nameOrId))
                .findFirst().orElse(null);
    }

    public Subsystem createSubsystem(String name, String description) {
        SubsystemService all = new SubsystemService(program);
        kb.subsystem.Subsystem s = kb.subsystem.Subsystem.create(line(name, "name"),
                description == null ? "" : description, all.loadAll().size());
        all.create(s);
        return new Subsystem(program, s);
    }

    public Subsystem addTo(Subsystem subsystem, Function... functions) {
        return add(subsystem, Arrays.stream(functions).map(MemberTargets::of).toList());
    }

    public Subsystem addTo(Subsystem subsystem, DataType... types) {
        return add(subsystem, Arrays.stream(types).map(MemberTargets::of).toList());
    }

    private Subsystem add(Subsystem subsystem, List<Member> members) {
        SubsystemService all = new SubsystemService(program);
        all.addMembers(subsystem.id(), members);
        kb.subsystem.Subsystem now = all.load(subsystem.id());
        if (now == null) {
            throw new IllegalArgumentException("There's no subsystem \"" + subsystem.name() + "\" any more");
        }
        return new Subsystem(program, now);
    }

    // ----------------------------------------------------------------

    private List<KbPage> stored() {
        return UserTemplates.split(service.loadAll()).pages();
    }

    private static List<Page> ordered(List<KbPage> pages) {
        return ReportPages.select(pages, new ReportPages.Selection(null, null, null)).stream()
                .map(e -> new Page(e.page())).toList();
    }

    private static KbPage find(List<KbPage> pages, Page page) {
        return pages.stream().filter(p -> p.getId().equals(page.id())).findFirst().orElseThrow(
                () -> new IllegalArgumentException("There's no page \"" + page.title() + "\" any more"));
    }

    private MentionIndex mentions() {
        long now = program.getModificationNumber();
        if (mentions == null || mentionsAsOf != now) {
            mentions = MentionIndexBuilder.build(program, stored());
            mentionsAsOf = now;
        }
        return mentions;
    }

    private static String line(String value, String what) {
        String s = value == null ? "" : value.trim().replaceAll("\\s+", " ");
        if (s.isEmpty()) {
            throw new IllegalArgumentException("It needs a " + what);
        }
        return s;
    }

    private static String normal(String text) {
        return text == null ? "" : text.replace("\r\n", "\n");
    }

    private static List<String> tags(List<String> tags) {
        List<String> result = new ArrayList<>();
        for (String tag : tags) {
            String t = line(tag, "tag");
            if (t.contains(",")) {
                throw new IllegalArgumentException("A tag can't have a comma in it: " + t);
            }
            if (!result.contains(t)) {
                result.add(t);
            }
        }
        return result;
    }
}
