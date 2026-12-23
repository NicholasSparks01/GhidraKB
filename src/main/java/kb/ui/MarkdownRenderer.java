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

import kb.embed.Embed;
import kb.embed.EmbedContent;
import kb.model.KbReference;

import java.net.URLEncoder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Minimal, dependency-free Markdown -> HTML renderer.
 *
 * Ghidra extensions ship as a single jar dropped into Ghidra's classpath,
 * and pulling in a full Markdown library (commonmark, flexmark, etc.) means
 * either shading a fat jar or fighting Ghidra's existing dependency set.
 * For an MVP, supporting a deliberately small subset of Markdown plus our
 * own kb-link syntax keeps the extension dependency-free and easy to ship.
 *
 * Supported syntax:
 *   # .. ######           headings
 *   **bold**, *italic*,   inline emphasis
 *   ~~strikethrough~~
 *   `code`                inline code (contents taken literally)
 *   [text](https://..)    web and mailto links (other schemes stay text)
 *   ```                   fenced code blocks
 *   ```mermaid            flowcharts and sequence diagrams (kb.mermaid)
 *   - item / * item       bullet lists, nested by indentation
 *   1. item               numbered lists (nestable, any start number)
 *   - [ ] / - [x] task    task items; the box links to kb-task://<line>
 *   | a | b | + |---|     pipe tables, with :--: alignment
 *   > quote               blockquotes (consecutive lines form one block,
 *                         itself rendered as markdown)
 *   > [!warning] Title    callouts (Obsidian's kinds and aliases)
 *   ---                   horizontal rule
 *   [[type:target|label]] kb-links (rendered as <a href="kb://type/target">
 *                         with class 'kb-<type>', the target URL-encoded;
 *                         links the caller reports as broken get class
 *                         'kb-link-broken')
 *   ![[decompile:main]]   embeds (kb.embed), on a line of their own, also
 *                         inside a code fence; else shown as the link
 *   blank-line-separated   paragraphs
 *
 * This is intentionally not a complete CommonMark implementation -- it
 * covers what a wiki page actually needs and is easy to extend later.
 */
public class MarkdownRenderer {

    public String render(String markdown) {
        return render(markdown, null);
    }

    /**
     * Renders the page body, optionally appending a caller-supplied block of
     * ready-made HTML (e.g. the "Linked from" backlinks section) inside the
     * same styled container. The appended HTML is trusted -- callers build it
     * themselves and are responsible for escaping any user text in it.
     */
    public String render(String markdown, String appendedHtml) {
        return render(markdown, appendedHtml, null);
    }

    /**
     * Renders like {@link #render(String, String)}, styling every kb-link
     * for which {@code isBroken} answers true (e.g. its function was renamed
     * or deleted) as a broken link. Links of an unknown type are always
     * broken. A null predicate treats every known-type link as fine.
     */
    public String render(String markdown, String appendedHtml, Predicate<KbReference> isBroken) {
        brokenCheck = isBroken;
        try {
            return renderWithCurrentCheck(markdown, appendedHtml);
        } finally {
            brokenCheck = null;
        }
    }

    // Set only for the duration of one render() call.
    private Predicate<KbReference> brokenCheck;
    private boolean mermaid = true;

    private Function<Embed, EmbedContent> embeds;

    /** What to show for embeds (null: show them as links). */
    public void setEmbeds(Function<Embed, EmbedContent> source) {
        embeds = source;
    }

    /** Whether ```mermaid blocks are drawn as diagrams (else shown as code). */
    public void setMermaidEnabled(boolean enabled) {
        mermaid = enabled;
    }

    private String renderWithCurrentCheck(String markdown, String appendedHtml) {
        String content;
        if (markdown == null || markdown.isEmpty()) {
            content = "<p class='empty-page'>This page is empty. Double-click it, or press Edit, to start writing.</p>";
        } else {
            content = renderBody(markdown);
        }
        if (appendedHtml != null && !appendedHtml.isEmpty()) {
            content = content + appendedHtml;
        }
        return buildPage(content);
    }

    /** Quotes nested deeper than this are drawn as if they weren't: each level
     *  is a call inside a call, and nobody means hundreds of them. */
    private static final int DEEPEST_QUOTE = 20;

    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.*?)(\\s+#+)?\\s*$");
    private static final Pattern LIST_ITEM = Pattern.compile("^([ \\t]*)([-*+]|(\\d{1,9})[.)])\\s+(.*)$");
    private static final Pattern TASK = Pattern.compile("^\\[([ xX])\\]\\s+(.*)$");
    private static final Pattern RULE = Pattern.compile("^(-{3,}|\\*{3,}|_{3,})$");
    private static final Pattern SEPARATOR_CELL = Pattern.compile("\\s*:?-+:?\\s*");
    private static final Pattern MD_LINK =
            Pattern.compile("\\[([^\\[\\]]+)\\]\\(((?:https?://|mailto:)[^)\\s]+)\\)");

    /** One open list in a nest of lists: its item indent and tag. */
    private record ListLevel(int indent, String tag) {
    }

    private String renderBody(String markdown) {
        return renderBody(markdown, 0, 0);
    }

    /** The line under a table's header: "| --- | :-: |". */
    private static boolean isTableSeparator(String line) {
        String cells = line.strip();
        if (cells.startsWith("|")) {
            cells = cells.substring(1);
        }
        if (cells.endsWith("|")) {
            cells = cells.substring(0, cells.length() - 1);
        }
        for (String cell : cells.split("\\|", -1)) {
            if (!SEPARATOR_CELL.matcher(cell).matches()) {
                return false;
            }
        }
        return true;
    }

    /** Renders markdown whose first line is line {@code lineOffset} of the
     *  page (so task boxes inside quotes still name their source line), and
     *  which is inside this many quotes. */
    private String renderBody(String markdown, int lineOffset, int quotes) {
        StringBuilder html = new StringBuilder();
        String[] lines = markdown.split("\n", -1);

        boolean inCodeBlock = false;
        boolean inParagraph = false;
        Deque<ListLevel> lists = new ArrayDeque<>();

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].endsWith("\r") ? lines[i].substring(0, lines[i].length() - 1) : lines[i];
            String trimmed = line.trim();

            if (trimmed.startsWith("```") && !inCodeBlock && mermaid
                    && trimmed.substring(3).trim().equalsIgnoreCase("mermaid")) {
                inParagraph = closeParagraph(html, inParagraph);
                closeLists(html, lists, -1);
                StringBuilder source = new StringBuilder();
                while (i + 1 < lines.length && !lines[i + 1].trim().startsWith("```")) {
                    source.append(lines[++i].replace("\r", "")).append('\n');
                }
                i++; // the closing fence (or past the end)
                html.append(MermaidImages.html(source.toString()));
                continue;
            }
            if (trimmed.startsWith("```")) {
                inParagraph = closeParagraph(html, inParagraph);
                closeLists(html, lists, -1);
                html.append(inCodeBlock ? "</pre>" : "<pre>");
                inCodeBlock = !inCodeBlock;
                continue;
            }
            Embed embed = embeds == null ? null : Embed.parse(line);
            if (inCodeBlock) {
                html.append(embed == null ? escapeHtml(line) + "\n" : EmbedHtml.inCode(embeds.apply(embed)));
                continue;
            }
            if (embed != null) {
                inParagraph = closeParagraph(html, inParagraph);
                closeLists(html, lists, -1);
                html.append(EmbedHtml.block(embeds.apply(embed)));
                continue;
            }
            if (trimmed.isEmpty()) {
                inParagraph = closeParagraph(html, inParagraph);
                closeLists(html, lists, -1);
                continue;
            }
            if (RULE.matcher(trimmed).matches()) {
                inParagraph = closeParagraph(html, inParagraph);
                closeLists(html, lists, -1);
                html.append("<hr>");
                continue;
            }
            Matcher heading = HEADING.matcher(trimmed);
            if (heading.matches()) {
                inParagraph = closeParagraph(html, inParagraph);
                closeLists(html, lists, -1);
                int level = heading.group(1).length();
                html.append("<h").append(level).append(">").append(inline(heading.group(2)))
                        .append("</h").append(level).append(">");
                continue;
            }
            if (trimmed.startsWith(">")) {
                inParagraph = closeParagraph(html, inParagraph);
                closeLists(html, lists, -1);
                // Consecutive quote lines form one block, rendered as
                // markdown in its own right (lists, code, nested quotes).
                int start = i;
                List<String> inner = new ArrayList<>();
                inner.add(unquote(line, quotes));
                while (i + 1 < lines.length && lines[i + 1].trim().startsWith(">")) {
                    i++;
                    inner.add(unquote(lines[i], quotes));
                }
                Callouts.Header callout = Callouts.parse(inner.get(0));
                if (callout != null) {
                    String body = String.join("\n", inner.subList(1, inner.size()));
                    String kind = callout.kind().name();
                    html.append("<div class='callout-").append(kind).append("'><div class='callout-title-")
                            .append(kind).append("'>").append(callout.kind().glyph()).append("&nbsp; ")
                            .append(inline(callout.title())).append("</div>");
                    if (!body.isBlank()) {
                        html.append(renderBody(body, lineOffset + start + 1, quotes + 1));
                    }
                    html.append("</div>");
                } else {
                    html.append("<blockquote>").append(renderBody(String.join("\n", inner), lineOffset + start, quotes + 1))
                            .append("</blockquote>");
                }
                continue;
            }
            if (line.indexOf('|') >= 0 && i + 1 < lines.length && lines[i + 1].indexOf('|') >= 0
                    && isTableSeparator(lines[i + 1])) {
                inParagraph = closeParagraph(html, inParagraph);
                closeLists(html, lists, -1);
                i = renderTable(html, lines, i);
                continue;
            }

            Matcher item = LIST_ITEM.matcher(line);
            if (item.matches()) {
                inParagraph = closeParagraph(html, inParagraph);
                int indent = indentWidth(item.group(1));
                String tag = item.group(3) != null ? "ol" : "ul";
                closeLists(html, lists, indent);
                if (lists.isEmpty() || indent > lists.peek().indent()) {
                    openList(html, lists, indent, tag, item.group(3));
                } else if (!lists.peek().tag().equals(tag)) {
                    ListLevel level = lists.pop();
                    html.append("</li></").append(level.tag()).append(">");
                    openList(html, lists, indent, tag, item.group(3));
                } else {
                    html.append("</li>");
                }
                html.append("<li>").append(listItemContent(item.group(4), lineOffset + i));
                continue;
            }
            if (!lists.isEmpty() && Character.isWhitespace(line.charAt(0))) {
                // An indented line under a list item continues that item.
                html.append("<br>").append(inline(trimmed));
                continue;
            }
            closeLists(html, lists, -1);

            if (!inParagraph) {
                html.append("<p>");
                inParagraph = true;
            } else {
                html.append("<br>");
            }
            html.append(inline(line));
        }

        if (inCodeBlock) {
            html.append("</pre>");
        }
        closeLists(html, lists, -1);
        closeParagraph(html, inParagraph);
        return html.toString();
    }

    /** A quote line without its first "&gt;" (and the space after it), or
     *  without any if it's too deep to draw more quotes inside. */
    private static String unquote(String line, int quotes) {
        if (quotes >= DEEPEST_QUOTE) {
            int i = 0;
            while (i < line.length() && (line.charAt(i) == '>' || Character.isWhitespace(line.charAt(i)))) {
                i++;
            }
            return line.substring(i);
        }
        String s = line.stripLeading().substring(1);
        return s.startsWith(" ") ? s.substring(1) : s;
    }

    private static void openList(StringBuilder html, Deque<ListLevel> lists, int indent, String tag, String number) {
        html.append("<").append(tag);
        if (number != null && !number.equals("1")) {
            html.append(" start='").append(Integer.parseInt(number)).append("'");
        }
        html.append(">");
        lists.push(new ListLevel(indent, tag));
    }

    /** Closes open lists nested deeper than {@code indent} (all of them
     *  for -1), each with the item it's in. */
    private static void closeLists(StringBuilder html, Deque<ListLevel> lists, int indent) {
        while (!lists.isEmpty() && lists.peek().indent() > indent) {
            html.append("</li></").append(lists.pop().tag()).append(">");
        }
    }

    private static int indentWidth(String whitespace) {
        int w = 0;
        for (char c : whitespace.toCharArray()) {
            w += c == '\t' ? 4 : 1;
        }
        return w;
    }

    /** A list item's content; "[ ] text" / "[x] text" becomes a task with
     *  a clickable box that toggles that source line (kb-task://line). */
    private String listItemContent(String content, int lineIndex) {
        Matcher task = TASK.matcher(content);
        if (!task.matches()) {
            return inline(content);
        }
        boolean done = !task.group(1).equals(" ");
        String box = "<a class='task' href='kb-task://" + lineIndex + "'>" + (done ? "\u2611" : "\u2610") + "</a> ";
        String text = inline(task.group(2));
        return box + (done ? "<span class='task-done'>" + text + "</span>" : text);
    }

    /** Renders a pipe table starting at {@code start} (header row; the
     *  separator row follows). Returns the index of its last line. */
    private int renderTable(StringBuilder html, String[] lines, int start) {
        List<String> header = splitRow(lines[start]);
        List<String> seps = splitRow(lines[start + 1]);
        String[] align = new String[header.size()];
        for (int c = 0; c < align.length; c++) {
            String sep = c < seps.size() ? seps.get(c).trim() : "";
            boolean left = sep.startsWith(":");
            boolean right = sep.endsWith(":");
            align[c] = left && right ? "center" : right ? "right" : null;
        }
        html.append("<table cellspacing='0' cellpadding='5'><tr>");
        for (int c = 0; c < header.size(); c++) {
            html.append(cellTag("th", align[c])).append(inline(header.get(c).trim())).append("</th>");
        }
        html.append("</tr>");
        int i = start + 2;
        for (; i < lines.length && !lines[i].trim().isEmpty() && lines[i].indexOf('|') >= 0; i++) {
            List<String> cells = splitRow(lines[i]);
            html.append("<tr>");
            for (int c = 0; c < header.size(); c++) {
                String cell = c < cells.size() ? cells.get(c).trim() : "";
                html.append(cellTag("td", align[c])).append(inline(cell)).append("</td>");
            }
            html.append("</tr>");
        }
        html.append("</table>");
        return i - 1;
    }

    private static String cellTag(String tag, String align) {
        return align == null ? "<" + tag + ">" : "<" + tag + " align='" + align + "'>";
    }

    /** Splits a table row on '|', except inside kb-links ([[t:x|label]]),
     *  code spans, or after a backslash. Outer pipes are optional. */
    static List<String> splitRow(String row) {
        String r = row.trim();
        if (r.startsWith("|")) {
            r = r.substring(1);
        }
        if (r.endsWith("|") && !r.endsWith("\\|")) {
            r = r.substring(0, r.length() - 1);
        }
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inCode = false;
        int linkDepth = 0;
        for (int k = 0; k < r.length(); k++) {
            char ch = r.charAt(k);
            if (ch == '\\' && k + 1 < r.length() && r.charAt(k + 1) == '|') {
                cell.append('|');
                k++;
            } else if (ch == '`') {
                inCode = !inCode;
                cell.append(ch);
            } else if (!inCode && r.startsWith("[[", k)) {
                linkDepth++;
                cell.append("[[");
                k++;
            } else if (!inCode && linkDepth > 0 && r.startsWith("]]", k)) {
                linkDepth--;
                cell.append("]]");
                k++;
            } else if (ch == '|' && !inCode && linkDepth == 0) {
                cells.add(cell.toString());
                cell.setLength(0);
            } else {
                cell.append(ch);
            }
        }
        cells.add(cell.toString());
        return cells;
    }

    private static boolean closeParagraph(StringBuilder html, boolean inParagraph) {
        if (inParagraph) {
            html.append("</p>");
        }
        return false;
    }

    /** Inline markup within one line: code spans (whose content is left
     *  alone), kb-links, [text](url) links to web/mail addresses only,
     *  **bold**, *italic* and ~~strikethrough~~. */
    private String inline(String text) {
        String escaped = escapeHtml(text);

        // Code spans first, parked behind placeholders, so nothing inside
        // them is taken as a link or emphasis.
        List<String> codeSpans = new ArrayList<>();
        Matcher code = Pattern.compile("`([^`]+)`").matcher(escaped);
        StringBuilder parked = new StringBuilder();
        while (code.find()) {
            code.appendReplacement(parked, Matcher.quoteReplacement("\u0001" + codeSpans.size() + "\u0002"));
            codeSpans.add("<code>" + code.group(1) + "</code>");
        }
        code.appendTail(parked);
        escaped = parked.toString();

        // kb-links next, since they contain characters ([[ ]]) we don't
        // want the other patterns matching inside.
        Matcher m = KbReference.LINK.matcher(escaped);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            // An embed that isn't shown in place is a link like any other.
            // ("Look![[page:x]]" keeps its exclamation mark.)
            boolean embed = m.start() > last && escaped.charAt(m.start() - 1) == '!'
                    && (m.start() == 1 || !Character.isLetterOrDigit(escaped.charAt(m.start() - 2)));
            sb.append(escaped, last, embed ? m.start() - 1 : m.start());
            String target = m.group(2);
            String rawTarget = unescapeHtml(target);
            KbReference.Type refType = KbReference.typeOf(m.group(1), rawTarget);
            String type = refType == null ? m.group(1) : refType.name().toLowerCase(Locale.ROOT);
            boolean labelled = m.group(3) != null && !(embed && m.group(3).matches("\\d+"));
            String label = labelled ? m.group(3) : defaultLabel(type, target);
            sb.append("<a class='")
                .append(isBrokenLink(refType, rawTarget) ? "kb-link-broken" : "kb-" + type.toLowerCase(Locale.ROOT))
                .append("' href='kb://")
                .append(type)
                .append("/")
                .append(URLEncoder.encode(rawTarget, StandardCharsets.UTF_8).replace("+", "%20"))
                .append("'>")
                .append(label)
                .append("</a>");
            last = m.end();
        }
        sb.append(escaped.substring(last));
        String result = sb.toString();

        Matcher link = MD_LINK.matcher(result);
        StringBuilder linked = new StringBuilder();
        while (link.find()) {
            String url = link.group(2).replace("'", "%27");
            link.appendReplacement(linked, Matcher.quoteReplacement(
                    "<a class='web' href='" + url + "'>" + link.group(1) + "</a>"));
        }
        link.appendTail(linked);
        result = linked.toString();

        result = result.replaceAll("\\*\\*([^*]+)\\*\\*", "<b>$1</b>");
        result = result.replaceAll("(?<!\\*)\\*([^*\\s][^*]*)\\*(?!\\*)", "<i>$1</i>");
        result = result.replaceAll("~~([^~]+)~~", "<strike>$1</strike>");

        for (int k = 0; k < codeSpans.size(); k++) {
            result = result.replace("\u0001" + k + "\u0002", codeSpans.get(k));
        }
        return result;
    }

    /** What an unlabelled link shows: its target, with a data type path
     *  shortened to the type's name (the tooltip has the full target). */
    private static String defaultLabel(String type, String escapedTarget) {
        String t = escapedTarget.trim();
        if (type.equalsIgnoreCase("datatype")) {
            int slash = t.lastIndexOf('/');
            if (slash >= 0 && slash < t.length() - 1) {
                return t.substring(slash + 1);
            }
        }
        return t;
    }

    private boolean isBrokenLink(KbReference.Type refType, String rawTarget) {
        return refType == null || brokenCheck != null && brokenCheck.test(new KbReference(refType, rawTarget, null));
    }

    private static String unescapeHtml(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
    }

    static String escapeHtml(String s) {
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    /** A centered message page (no page selected, empty KB...) in the
     *  same theme as rendered pages. */
    public String renderMessage(String title, String hint) {
        String body = "<div class='message'><p class='message-title'>" + escapeHtml(title == null ? "" : title)
                + "</p>" + (hint == null || hint.isEmpty() ? ""
                        : "<p class='message-hint'>" + escapeHtml(hint).replace("\n", "<br>") + "</p>")
                + "</div>";
        return buildPage(body);
    }

    /** A page around already-rendered HTML (the dashboard). */
    public String renderHtml(String bodyHtml) {
        return buildPage(bodyHtml);
    }

    /** Wraps rendered content in a page whose stylesheet is built from the
     *  current Ghidra theme (see {@link KbTheme}), so pages match light and
     *  dark themes. Swing's HTML renderer understands only a subset of
     *  CSS 1 -- no rounded corners or line-height -- so the styling stays
     *  within what it actually draws. */
    private String buildPage(String content) {
        return "<html><head><style>" + stylesheet() + "</style></head><body><div class='container'>"
                + content + "</div></body></html>";
    }

    static String stylesheet() {
        String bg = KbTheme.hex(KbTheme.background());
        String fg = KbTheme.hex(KbTheme.foreground());
        String muted = KbTheme.hex(KbTheme.muted());
        String subtle = KbTheme.hex(KbTheme.subtle());
        String border = KbTheme.hex(KbTheme.border());
        String accent = KbTheme.hex(KbTheme.accent());
        java.awt.Font font = KbTheme.uiFont();
        int size = Math.max(11, font.getSize());
        String family = font.getFamily();
        String mono = "Consolas, 'JetBrains Mono', 'DejaVu Sans Mono', monospace";
        StringBuilder css = new StringBuilder();
        css.append("body { margin: 0; padding: 0; background-color: ").append(bg)
                .append("; color: ").append(fg).append("; font-family: '").append(family)
                .append("', 'Segoe UI', sans-serif; font-size: ").append(size).append("px; }\n");
        css.append(".container { padding: 14px 20px 20px 20px; }\n");
        css.append("h1 { font-size: ").append(size + 9).append("px; font-weight: bold; margin-top: 2px;"
                + " margin-bottom: 10px; padding-bottom: 5px; border-bottom: 1px solid ").append(border).append("; }\n");
        css.append("h2 { font-size: ").append(size + 5).append("px; font-weight: bold; margin-top: 18px;"
                + " margin-bottom: 6px; padding-bottom: 3px; border-bottom: 1px solid ").append(border).append("; }\n");
        css.append("h3 { font-size: ").append(size + 2).append("px; font-weight: bold; margin-top: 14px; margin-bottom: 4px; }\n");
        css.append("h4 { font-size: ").append(size).append("px; font-weight: bold; margin-top: 12px; margin-bottom: 4px; }\n");
        css.append("h5, h6 { font-size: ").append(size - 1).append("px; font-weight: bold; color: ").append(muted)
                .append("; margin-top: 10px; margin-bottom: 4px; }\n");
        css.append("p { margin-top: 6px; margin-bottom: 6px; }\n");
        css.append("a { color: ").append(accent).append("; text-decoration: none; }\n");
        css.append("ul, ol { margin-top: 4px; margin-bottom: 4px; margin-left: 22px; }\n");
        css.append("li { margin-top: 2px; margin-bottom: 2px; }\n");
        css.append("code { font-family: ").append(mono).append("; font-size: ").append(size - 1)
                .append("px; background-color: ").append(subtle).append("; }\n");
        css.append("pre { font-family: ").append(mono).append("; font-size: ").append(size - 1)
                .append("px; background-color: ").append(subtle).append("; border: 1px solid ").append(border)
                .append("; padding: 8px 10px; margin-top: 8px; margin-bottom: 8px; }\n");
        css.append("blockquote { margin: 8px 0px 8px 0px; padding: 4px 12px; color: ").append(muted)
                .append("; border-left: 3px solid ").append(accent).append("; background-color: ").append(subtle)
                .append("; }\n");
        css.append("blockquote p { margin-top: 2px; margin-bottom: 2px; }\n");
        for (Callouts.Kind k : Callouts.kinds()) {
            String strong = KbTheme.hex(KbTheme.hueStrong(k.hue()));
            css.append(".callout-").append(k.name()).append(" { margin-top: 8px; margin-bottom: 8px; padding: 6px 12px; ")
                    .append("background-color: ").append(KbTheme.hex(KbTheme.hueBackground(k.hue())))
                    .append("; border-left: 3px solid ").append(strong).append("; }\n");
            css.append(".callout-title-").append(k.name()).append(" { color: ").append(strong)
                    .append("; font-weight: bold; margin-bottom: 2px; }\n");
        }
        css.append(".diagram { margin-top: 8px; margin-bottom: 8px; }\n");
        css.append("hr { border-top: 1px solid ").append(border).append("; margin-top: 12px; margin-bottom: 12px; }\n");
        css.append("table { margin-top: 8px; margin-bottom: 8px; border: 1px solid ").append(border).append("; }\n");
        css.append("th { background-color: ").append(subtle).append("; font-weight: bold; text-align: left;"
                + " padding: 4px 10px; border: 1px solid ").append(border).append("; }\n");
        css.append("td { padding: 4px 10px; border: 1px solid ").append(border).append("; }\n");
        css.append(".task-done { color: ").append(muted).append("; text-decoration: line-through; }\n");
        css.append("a.task { text-decoration: none; color: ").append(accent).append("; font-family: '")
                .append(family).append("', 'Segoe UI Symbol', sans-serif; }\n");
        for (KbReference.Type t : KbReference.Type.values()) {
            css.append("a.kb-").append(t.name().toLowerCase()).append(" { background-color: ")
                    .append(KbTheme.hex(KbTheme.linkBackground(t))).append("; color: ")
                    .append(KbTheme.hex(KbTheme.linkForeground(t))).append("; text-decoration: none; }\n");
        }
        css.append("a.kb-link-broken { background-color: ").append(KbTheme.hex(KbTheme.brokenBackground()))
                .append("; color: ").append(KbTheme.hex(KbTheme.brokenForeground()))
                .append("; text-decoration: line-through; }\n");
        css.append("a.web { color: ").append(accent).append("; text-decoration: underline; }\n");
        css.append(".empty-page { color: ").append(muted).append("; font-style: italic; }\n");
        css.append(".backlinks { margin-top: 18px; color: ").append(muted).append("; }\n");
        css.append(".backlinks-title { font-size: ").append(size - 2).append("px; font-weight: bold; color: ")
                .append(muted).append("; margin-bottom: 4px; }\n");
        css.append(".message { margin-top: 60px; text-align: center; }\n");
        css.append(".message-title { font-size: ").append(size + 3).append("px; font-weight: bold; color: ")
                .append(fg).append("; margin-bottom: 4px; }\n");
        css.append(".message-hint { color: ").append(muted).append("; }\n");
        css.append(".welcome { margin-top: 10px; }\n");
        css.append(".welcome-title { font-size: ").append(size + 7).append("px; font-weight: bold; }\n");
        EmbedHtml.appendStyles(css, size);
        DashboardRenderer.appendStyles(css, size);
        return css.toString();
    }
}
