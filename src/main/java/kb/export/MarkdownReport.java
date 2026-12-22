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
package kb.export;

import ghidra.program.model.address.Address;
import ghidra.program.model.data.DataType;
import ghidra.program.model.listing.Bookmark;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Program;
import ghidra.program.model.symbol.Symbol;
import ghidra.util.exception.CancelledException;
import ghidra.util.task.TaskMonitor;
import kb.embed.Embed;
import kb.embed.EmbedContent;
import kb.embed.EmbedContent.Span;
import kb.embed.EmbedReader;
import kb.export.ReportPages.Entry;
import kb.model.KbPage;
import kb.model.KbReference;
import kb.model.PageLinks;
import kb.model.PageStatus;
import kb.storage.KbTargets;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Writes pages out as one markdown document that makes sense without Ghidra:
 * a table of contents, the pages under headings that follow the tree, links
 * spelled out as names and addresses (or, between pages in the document,
 * links within it), embeds written out in full, and at the end tables of the
 * bookmark categories and addresses that the pages refer to.
 */
public final class MarkdownReport {

    /** What's in a report's heading. */
    public record Header(String title, String filter, LocalDate date) {
    }

    private static final Pattern HEADING = Pattern.compile("^ {0,3}(#{1,6})\\s+(.*?)(\\s+#+)?\\s*$");
    private static final Pattern RULE = Pattern.compile("^(-{3,}|\\*{3,}|_{3,})$");
    /** What can come before an embed: a quote's markers, indentation. */
    private static final Pattern LEAD = Pattern.compile("^((?:\\s*>)*+\\s*)(.*)$");
    private static final Pattern CODE_SPAN = Pattern.compile("(`+)(?!`).*?(?<!`)\\1(?!`)");
    private static final int MOST_BOOKMARKS = 1000;

    private final Program program;
    private final List<Entry> entries;
    private final PageLinks.Index allPages;
    private final PageStatus.Workflow workflow;
    private final EmbedReader embeds;
    private final TaskMonitor monitor;

    private final StringBuilder out = new StringBuilder();
    /** Of the pages with text in the report, by page id. */
    private final Map<String, String> anchors = new HashMap<>();
    private final Map<Embed, EmbedContent> embedCache = new HashMap<>();
    private final Map<Address, Set<KbPage>> addresses = new TreeMap<>();
    private final Map<String, String> bookmarkAnchors = new LinkedHashMap<>();

    /**
     * @param allPages every page, to tell a link to a page that's not in the
     *        report from a broken one
     * @param embeds reads what embeds show; not closed here
     */
    public MarkdownReport(Program program, List<Entry> entries, List<KbPage> allPages, PageStatus.Workflow workflow,
            EmbedReader embeds, TaskMonitor monitor) {
        this.program = program;
        this.entries = entries;
        this.allPages = new PageLinks.Index(allPages);
        this.workflow = workflow;
        this.embeds = embeds;
        this.monitor = monitor;
    }

    public String write(Header header) throws CancelledException {
        monitor.initialize(entries.size());
        int number = 0;
        for (Entry e : entries) {
            anchors.put(e.page().getId(), "page-" + ++number);
        }
        line("# " + escape(header.title()));
        line("");
        line("- Program: " + code(program.getName()) + " (" + program.getLanguageID() + ")");
        String hash = program.getExecutableSHA256();
        if (hash != null && !hash.isBlank()) {
            line("- SHA-256: " + code(hash));
        }
        line("- Exported: " + header.date());
        int count = ReportPages.count(entries);
        line("- Pages: " + count + (header.filter().isEmpty() ? "" : " (" + escape(header.filter()) + ")"));
        line("");
        line("## Contents");
        line("");
        int contentsEnd = out.length();

        for (Entry e : entries) {
            monitor.checkCancelled();
            monitor.setMessage("Exporting " + title(e.page()));
            page(e);
            monitor.incrementProgress(1);
        }
        bookmarkTables();
        addressTable();
        out.insert(contentsEnd, contents());
        return out.toString().stripTrailing() + "\n";
    }

    private void line(String text) {
        out.append(text).append('\n');
    }

    private String contents() {
        StringBuilder toc = new StringBuilder();
        for (Entry e : entries) {
            toc.append("  ".repeat(e.depth())).append("- [").append(escape(title(e.page()))).append("](#")
                    .append(anchors.get(e.page().getId())).append(")\n");
        }
        if (!bookmarkAnchors.isEmpty()) {
            toc.append("- [Bookmarks](#bookmarks)\n");
        }
        if (!addresses.isEmpty()) {
            toc.append("- [Referenced addresses](#referenced-addresses)\n");
        }
        return toc.append('\n').toString();
    }

    // ----------------------------------------------------------------
    // Pages
    // ----------------------------------------------------------------

    private void page(Entry e) throws CancelledException {
        KbPage page = e.page();
        int level = Math.min(6, e.depth() + 2);
        line("<a id=\"" + anchors.get(page.getId()) + "\"></a>");
        line("");
        line("#".repeat(level) + " " + escape(title(page)));
        line("");
        if (!e.included()) {
            return;
        }
        String about = about(page);
        if (!about.isEmpty()) {
            line("*" + about + "*");
            line("");
        }
        body(page, level);
        line("");
    }

    private String about(KbPage page) {
        List<String> parts = new ArrayList<>();
        PageStatus.Status status = workflow.find(PageStatus.of(page.getTags()));
        if (status != null) {
            parts.add("Status: " + escape(status.name()));
        }
        List<String> tags = PageStatus.withoutStatus(page.getTags());
        if (!tags.isEmpty()) {
            parts.add("Tags: " + escape(String.join(", ", tags)));
        }
        if (page.getLastModifiedAt() > 0) {
            String who = page.getLastModifiedBy();
            parts.add("Last edited" + (who == null || who.isBlank() ? "" : " by " + escape(who)) + " on "
                    + LocalDate.ofInstant(Instant.ofEpochMilli(page.getLastModifiedAt()), ZoneId.systemDefault()));
        }
        return String.join(" \u00b7 ", parts);
    }

    private void body(KbPage page, int pageLevel) throws CancelledException {
        String text = page.getMarkdownBody() == null ? "" : page.getMarkdownBody();
        List<String> lines = new ArrayList<>(List.of(text.replace("\r", "").split("\n", -1)));
        dropRepeatedTitle(lines, title(page));
        int shift = pageLevel + 1 - topHeading(lines);

        boolean inCode = false;
        boolean inDiagram = false;
        String before = "";
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                inDiagram = !inCode && trimmed.substring(3).trim().equalsIgnoreCase("mermaid");
                inCode = !inCode;
                line(line);
            } else if (inDiagram) {
                line(line);
            } else if (embed(page, line, inCode)) {
                before = ""; // it ends with an empty line of its own
                continue;
            } else if (inCode) {
                line(line);
            } else if (trimmed.isEmpty() && endsWithEmptyLine("")) {
                continue; // one is enough: an embed ends with its own
            } else {
                Matcher heading = HEADING.matcher(line);
                if (heading.matches()) {
                    int level = Math.max(1, Math.min(6, heading.group(1).length() + shift));
                    line("#".repeat(level) + " " + links(page, heading.group(2)));
                } else {
                    if (RULE.matcher(trimmed).matches() && !before.isBlank()) {
                        line(""); // right under text, it'd make that a heading
                    }
                    line(links(page, line));
                }
            }
            before = line;
        }
        if (inCode) {
            line("```"); // left open: don't swallow the rest of the report
        }
    }

    /** A page's text usually opens with its title, which the report has
     *  just given. */
    private static void dropRepeatedTitle(List<String> lines, String title) {
        for (int i = 0; i < lines.size(); i++) {
            if (!lines.get(i).isBlank()) {
                Matcher m = HEADING.matcher(lines.get(i));
                if (m.matches() && m.group(2).trim().equalsIgnoreCase(title)) {
                    lines.subList(0, i + 1).clear();
                }
                break;
            }
        }
        while (!lines.isEmpty() && lines.get(0).isBlank()) {
            lines.remove(0);
        }
        while (!lines.isEmpty() && lines.get(lines.size() - 1).isBlank()) {
            lines.remove(lines.size() - 1);
        }
    }

    /** The highest level of heading in the text: it goes right below the
     *  page's own. */
    private static int topHeading(List<String> lines) {
        int top = 7;
        boolean inCode = false;
        for (String line : lines) {
            if (line.trim().startsWith("```")) {
                inCode = !inCode;
            } else if (!inCode) {
                Matcher m = HEADING.matcher(line);
                if (m.matches()) {
                    top = Math.min(top, m.group(1).length());
                }
            }
        }
        return top;
    }

    // ----------------------------------------------------------------
    // Embeds
    // ----------------------------------------------------------------

    /** Writes the line out if it's an embed; false if it isn't. */
    private boolean embed(KbPage page, String line, boolean inCode) throws CancelledException {
        Matcher m = LEAD.matcher(line);
        if (!m.matches()) {
            return false;
        }
        Embed embed = Embed.parse(m.group(2));
        if (embed == null) {
            return false;
        }
        String lead = m.group(1);
        EmbedContent content = read(embed);
        if (content.link() != null) {
            note(page, content.link());
        }
        List<String> lines = new ArrayList<>();
        if (inCode) {
            if (content.problem() != null) {
                lines.add("// " + content.title() + ": " + content.problem());
            } else {
                lines.addAll(content.textLines());
                if (content.more() > 0) {
                    lines.add("// " + more(content));
                }
            }
        } else {
            String title = "**" + code(content.title()) + "**";
            if (content.problem() != null) {
                lines.add(title + ": *" + escape(content.problem()) + "*");
            } else {
                lines.add(title + " (" + escape(content.detail()) + ")");
                lines.add("");
                if (content.columns() != null) {
                    table(content, lines);
                } else {
                    List<String> text = content.textLines();
                    String fence = fenceFor(text);
                    lines.add(fence + (embed.kind() == Embed.Kind.DISASM ? "asm" : "c"));
                    lines.addAll(text);
                    lines.add(fence);
                }
                if (content.more() > 0) {
                    lines.add("");
                    lines.add("*" + more(content) + "*");
                }
            }
            lines.add("");
            if (!endsWithEmptyLine(lead)) {
                line(lead.stripTrailing());
            }
        }
        for (String l : lines) {
            line((lead + l).stripTrailing());
        }
        return true;
    }

    /** Whether the last line written has nothing on it but this lead. */
    private boolean endsWithEmptyLine(String lead) {
        int end = out.length() - 1;
        int start = out.lastIndexOf("\n", end - 1) + 1;
        String last = out.substring(start, Math.max(start, end)).strip();
        return last.isEmpty() || last.equals(lead.strip());
    }

    private EmbedContent read(Embed embed) throws CancelledException {
        monitor.checkCancelled();
        EmbedContent content = embedCache.get(embed);
        if (content == null) {
            // On screen, long ones are cut short unless the embed says how
            // much to show. Here there's room, except that "from an address
            // on" has no end to go to.
            boolean openEnded = embed.kind() == Embed.Kind.DISASM
                    && KbReference.typeOf("disasm", embed.target()) == KbReference.Type.ADDRESS;
            Embed all = embed.limit() > 0 || openEnded ? embed
                    : new Embed(embed.kind(), embed.target(), Embed.MAX_LINES);
            content = embeds.read(all, monitor);
            monitor.checkCancelled(); // stopped half way, it reads as a failure
            embedCache.put(embed, content);
        }
        return content;
    }

    private static String more(EmbedContent content) {
        return content.more() + (content.more() == 1 ? " more line" : " more lines") + " not shown";
    }

    private static String fenceFor(List<String> text) {
        String fence = "```";
        while (true) {
            String f = fence;
            if (text.stream().noneMatch(l -> l.contains(f))) {
                return fence;
            }
            fence += "`";
        }
    }

    private static void table(EmbedContent content, List<String> lines) {
        if (content.rows().isEmpty()) {
            lines.add("*It has no fields.*");
            return;
        }
        int columns = content.columns().size();
        boolean[] used = new boolean[columns];
        for (List<Span> row : content.rows()) {
            for (int c = 0; c < columns; c++) {
                used[c] |= !row.get(c).text().isBlank();
            }
        }
        List<String> head = new ArrayList<>();
        for (int c = 0; c < columns; c++) {
            if (used[c]) {
                head.add(content.columns().get(c));
            }
        }
        lines.add(row(head));
        lines.add("|" + "---|".repeat(head.size()));
        for (List<Span> row : content.rows()) {
            List<String> cells = new ArrayList<>();
            for (int c = 0; c < columns; c++) {
                if (used[c]) {
                    String text = row.get(c).text();
                    cells.add(text.isBlank() ? "" : row.get(c).style() == EmbedContent.Style.COMMENT ? escape(text)
                            : code(text));
                }
            }
            lines.add(row(cells));
        }
    }

    private static String row(List<String> cells) {
        StringBuilder sb = new StringBuilder("|");
        for (String cell : cells) {
            sb.append(' ').append(cell.replace("|", "\\|")).append(" |");
        }
        return sb.toString();
    }

    // ----------------------------------------------------------------
    // Links
    // ----------------------------------------------------------------

    /** The text with its kb-links spelled out, except those in code. */
    private String links(KbPage page, String text) {
        if (!text.contains("[[")) {
            return text;
        }
        StringBuilder sb = new StringBuilder();
        Matcher code = CODE_SPAN.matcher(text);
        int last = 0;
        while (code.find()) {
            sb.append(linksOutsideCode(page, text.substring(last, code.start()))).append(code.group());
            last = code.end();
        }
        return sb.append(linksOutsideCode(page, text.substring(last))).toString();
    }

    private String linksOutsideCode(KbPage page, String text) {
        Matcher m = KbReference.LINK.matcher(text);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            // An embed in the middle of text reads as a link, like on screen.
            boolean embed = m.start() > last && text.charAt(m.start() - 1) == '!'
                    && (m.start() == 1 || !Character.isLetterOrDigit(text.charAt(m.start() - 2)));
            sb.append(text, last, embed ? m.start() - 1 : m.start());
            last = m.end();
            String target = m.group(2).trim();
            KbReference.Type type = KbReference.typeOf(m.group(1), target);
            String label = m.group(3) == null || embed && m.group(3).trim().matches("\\d+") ? null
                    : m.group(3).trim();
            sb.append(type == null ? m.group() : link(page, new KbReference(type, target, label)));
        }
        return sb.append(text.substring(last)).toString();
    }

    private String link(KbPage page, KbReference ref) {
        String target = ref.getTarget();
        String label = ref.getLabel() == null || ref.getLabel().isBlank() ? null : ref.getLabel();
        switch (ref.getType()) {
            case PAGE -> {
                KbPage to = allPages.find(target);
                String text = escape(label != null ? label : to != null ? title(to) : target);
                String anchor = to == null ? null : anchors.get(to.getId());
                return to == null ? missing(text) : anchor == null ? text : "[" + text + "](#" + anchor + ")";
            }
            case BOOKMARK -> {
                List<Bookmark> marks = KbTargets.findBookmarks(program, target);
                String text = escape(label != null ? label : target);
                if (marks.isEmpty()) {
                    return missing(text);
                }
                String anchor = bookmarkAnchors.computeIfAbsent(target,
                        k -> "bookmarks-" + (bookmarkAnchors.size() + 1));
                return "[" + text + "](#" + anchor + ") (" + marks.size()
                        + (marks.size() == 1 ? " bookmark)" : " bookmarks)");
            }
            case DATATYPE -> {
                DataType dt = KbTargets.findDataType(program, target);
                String name = dt != null ? dt.getName() : target.substring(target.lastIndexOf('/') + 1);
                String text = label != null ? escape(label) : code(name);
                return dt == null ? missing(text) : text + " (" + code(dt.getPathName()) + ")";
            }
            default -> {
                List<Address> at = note(page, ref);
                if (at.isEmpty()) {
                    return missing(label != null ? escape(label) : code(target));
                }
                String address = at.get(0).toString();
                String more = at.size() == 1 ? "" : " and " + (at.size() - 1) + " more";
                String name = ref.getType() == KbReference.Type.ADDRESS ? nameAt(at.get(0))
                        : nameOf(ref, at.get(0));
                if (label == null && name.isEmpty()) {
                    return code(address);
                }
                boolean sameName = name.isEmpty() || name.equals(label) || label == null && name.contains(address);
                return (label != null ? escape(label) : code(name)) + (label != null && !sameName
                        ? " (" + code(name) + ", " + address + more + ")"
                        : label == null && sameName ? more : " (" + address + more + ")");
            }
        }
    }

    private static String missing(String text) {
        return text + " *(not found)*";
    }

    private String nameOf(KbReference ref, Address at) {
        Function f = ref.getType() == KbReference.Type.FUNCTION ? program.getFunctionManager().getFunctionAt(at)
                : null;
        return f != null ? f.getName() : ref.getTarget();
    }

    /** The name of what's at an address; empty if nobody named it. */
    private String nameAt(Address at) {
        Symbol s = program.getSymbolTable().getPrimarySymbol(at);
        return s == null || s.isDynamic() ? "" : s.getName();
    }

    /** Where a link leads, taken down for the table at the end. */
    private List<Address> note(KbPage page, KbReference ref) {
        List<Address> found = new ArrayList<>();
        switch (ref.getType()) {
            case FUNCTION -> {
                Function f = KbTargets.findFunction(program, ref.getTarget());
                if (f != null) {
                    found.add(f.getEntryPoint());
                }
            }
            case ADDRESS -> {
                Address a = KbTargets.parseAddress(program, ref.getTarget());
                if (a != null) {
                    found.add(a);
                }
            }
            case SYMBOL -> KbTargets.findSymbols(program, ref.getTarget()).forEach(s -> found.add(s.getAddress()));
            default -> {
                // Data types and pages have no address; bookmarks get a
                // table of their own.
            }
        }
        for (Address a : found) {
            addresses.computeIfAbsent(a, k -> new LinkedHashSet<>()).add(page);
        }
        return found;
    }

    // ----------------------------------------------------------------
    // Tables at the end
    // ----------------------------------------------------------------

    private void bookmarkTables() throws CancelledException {
        if (bookmarkAnchors.isEmpty()) {
            return;
        }
        line("<a id=\"bookmarks\"></a>");
        line("");
        line("## Bookmarks");
        line("");
        for (Map.Entry<String, String> e : bookmarkAnchors.entrySet()) {
            monitor.checkCancelled();
            line("<a id=\"" + e.getValue() + "\"></a>");
            line("");
            line("### " + escape(e.getKey()));
            line("");
            line(row(List.of("Address", "Where", "Type", "Comment")));
            line("|---|---|---|---|");
            List<Bookmark> marks = KbTargets.findBookmarks(program, e.getKey());
            for (Bookmark b : marks.subList(0, Math.min(MOST_BOOKMARKS, marks.size()))) {
                String comment = b.getComment() == null ? "" : b.getComment().strip().replaceAll("\\s+", " ");
                line(row(List.of(code(b.getAddress().toString()), where(b.getAddress()), escape(b.getTypeString()),
                        escape(comment))));
            }
            if (marks.size() > MOST_BOOKMARKS) {
                line("");
                line("*" + (marks.size() - MOST_BOOKMARKS) + " more not shown*");
            }
            line("");
        }
    }

    private void addressTable() throws CancelledException {
        if (addresses.isEmpty()) {
            return;
        }
        line("<a id=\"referenced-addresses\"></a>");
        line("");
        line("## Referenced addresses");
        line("");
        line(row(List.of("Address", "Label", "Function", "Pages")));
        line("|---|---|---|---|");
        for (Map.Entry<Address, Set<KbPage>> e : addresses.entrySet()) {
            monitor.checkCancelled();
            String name = nameAt(e.getKey());
            List<String> pages = new ArrayList<>();
            for (KbPage p : e.getValue()) {
                pages.add("[" + escape(title(p)) + "](#" + anchors.get(p.getId()) + ")");
            }
            line(row(List.of(code(e.getKey().toString()), name.isEmpty() ? "" : code(name), where(e.getKey()),
                    String.join(", ", pages))));
        }
        line("");
    }

    /** The function an address is in, and how far; empty outside any. */
    private String where(Address at) {
        Function f = program.getFunctionManager().getFunctionContaining(at);
        if (f == null) {
            return "";
        }
        Address entry = f.getEntryPoint();
        if (at.equals(entry) || !at.hasSameAddressSpace(entry)) {
            return code(f.getName());
        }
        long offset = at.subtract(entry);
        return code(f.getName() + (offset < 0 ? "-0x" : "+0x") + Long.toHexString(Math.abs(offset)));
    }

    // ----------------------------------------------------------------
    // Text
    // ----------------------------------------------------------------

    private static String title(KbPage page) {
        return page.getTitle() == null || page.getTitle().isBlank() ? "(untitled)" : page.getTitle().strip();
    }

    /** Text that's to be read as it is, not as markdown. Underscores inside
     *  words are fine as they are, and common in names. */
    static String escape(String text) {
        return text.replaceAll("([\\\\`*\\[\\]<>])", "\\\\$1")
                .replaceAll("(?<![A-Za-z0-9])_|_(?![A-Za-z0-9])", "\\\\_");
    }

    /** As a code span, whatever backticks it has. */
    static String code(String text) {
        String fence = "`";
        while (text.contains(fence)) {
            fence += "`";
        }
        String pad = text.startsWith("`") || text.endsWith("`") ? " " : "";
        return fence + pad + text + pad + fence;
    }
}
