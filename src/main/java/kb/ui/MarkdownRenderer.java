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

import kb.model.KbReference;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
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
 *   # / ## / ###          headings
 *   **bold**, *italic*    inline emphasis
 *   `code`                inline code
 *   ```                   fenced code blocks
 *   - item / * item       bullet lists
 *   1. item                numbered lists
 *   > quote               blockquote
 *   [[type:target|label]] kb-links (rendered as <a href="kb://type/target">
 *                         with class 'kb-<type>', the target URL-encoded;
 *                         links the caller reports as broken get class
 *                         'kb-link-broken')
 *   blank-line-separated   paragraphs
 *
 * This is intentionally not a complete CommonMark implementation -- it
 * covers what a wiki page actually needs and is easy to extend later.
 */
public class MarkdownRenderer {

    private static final Pattern KB_LINK =
            Pattern.compile("\\[\\[(\\w+):([^|\\]]+)(?:\\|([^\\]]+))?]]");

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

    private String renderBody(String markdown) {
        StringBuilder html = new StringBuilder();
        String[] lines = markdown.split("\n", -1);

        boolean inCodeBlock = false;
        boolean inList = false;
        String listTag = "ul";
        boolean inParagraph = false;

        for (String rawLine : lines) {
            String line = rawLine;

            if (line.trim().startsWith("```")) {
                if (inCodeBlock) {
                    html.append("</pre>");
                    inCodeBlock = false;
                } else {
                    closeParagraphIfOpen(html, inParagraph);
                    inParagraph = false;
                    html.append("<pre>");
                    inCodeBlock = true;
                }
                continue;
            }
            if (inCodeBlock) {
                html.append(escapeHtml(line)).append("\n");
                continue;
            }

            if (line.trim().matches("^-{3,}$")) {
                closeParagraphIfOpen(html, inParagraph);
                inParagraph = false;

                if (inList) {
                    html.append("</").append(listTag).append(">");
                    inList = false;
                }

                html.append("<hr>");
                continue;
            }

            if (line.trim().isEmpty()) {
                if (inList) {
                    html.append("</").append(listTag).append(">");
                    inList = false;
                }
                closeParagraphIfOpen(html, inParagraph);
                inParagraph = false;
                continue;
            }

            // Headings
            Matcher heading = Pattern.compile("^(#{1,3})\\s+(.*)$").matcher(line);
            if (heading.matches()) {
                if (inList) {
                    html.append("</").append(listTag).append(">");
                    inList = false;
                }
                closeParagraphIfOpen(html, inParagraph);
                inParagraph = false;
                int level = heading.group(1).length();
                html.append("<h").append(level).append(">")
                        .append(inline(heading.group(2)))
                        .append("</h").append(level).append(">");
                continue;
            }

            // Blockquote
            if (line.trim().startsWith("> ")) {
                closeParagraphIfOpen(html, inParagraph);
                inParagraph = false;
                html.append("<blockquote>").append(inline(line.trim().substring(2)))
                        .append("</blockquote>");
                continue;
            }

            // Bullet list
            Matcher bullet = Pattern.compile("^[-*]\\s+(.*)$").matcher(line.trim());
            if (bullet.matches()) {
                if (!inList || !listTag.equals("ul")) {
                    if (inList) {
                        html.append("</").append(listTag).append(">");
                    }
                    html.append("<ul>");
                    listTag = "ul";
                    inList = true;
                }
                html.append("<li>").append(inline(bullet.group(1))).append("</li>");
                continue;
            }

            // Numbered list
            Matcher numbered = Pattern.compile("^\\d+\\.\\s+(.*)$").matcher(line.trim());
            if (numbered.matches()) {
                if (!inList || !listTag.equals("ol")) {
                    if (inList) {
                        html.append("</").append(listTag).append(">");
                    }
                    html.append("<ol>");
                    listTag = "ol";
                    inList = true;
                }
                html.append("<li>").append(inline(numbered.group(1))).append("</li>");
                continue;
            }

            if (inList) {
                html.append("</").append(listTag).append(">");
                inList = false;
            }

            // Plain paragraph text
            if (!inParagraph) {
                html.append("<p>");
                inParagraph = true;
            } else {
                html.append("<br>");
            }
            html.append(inline(line));
        }

        if (inList) {
            html.append("</").append(listTag).append(">");
        }
        closeParagraphIfOpen(html, inParagraph);

        return html.toString();
    }

    private void closeParagraphIfOpen(StringBuilder html, boolean inParagraph) {
        if (inParagraph) {
            html.append("</p>");
        }
    }

    /** Handles inline emphasis, inline code, and kb-links within one line. */
    private String inline(String text) {
        String escaped = escapeHtml(text);

        // kb-links first, since they contain characters ([[ ]]) we don't
        // want bold/italic regex accidentally matching inside.
        Matcher m = KB_LINK.matcher(escaped);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            sb.append(escaped, last, m.start());
            String type = m.group(1);
            String target = m.group(2);
            String label = m.group(3) != null ? m.group(3) : defaultLabel(type, target);
            String rawTarget = unescapeHtml(target);
            sb.append("<a class='")
                .append(isBrokenLink(type, rawTarget) ? "kb-link-broken" : "kb-" + type.toLowerCase(Locale.ROOT))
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

        result = result.replaceAll("\\*\\*([^*]+)\\*\\*", "<b>$1</b>");
        result = result.replaceAll("(?<!\\*)\\*([^*]+)\\*(?!\\*)", "<i>$1</i>");
        result = result.replaceAll("`([^`]+)`", "<code>$1</code>");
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

    private boolean isBrokenLink(String type, String rawTarget) {
        KbReference.Type refType;
        try {
            refType = KbReference.Type.valueOf(type.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return true;
        }
        return brokenCheck != null && brokenCheck.test(new KbReference(refType, rawTarget, null));
    }

    private static String unescapeHtml(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
    }

    private String escapeHtml(String s) {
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
        css.append(".empty-page { color: ").append(muted).append("; font-style: italic; }\n");
        css.append(".backlinks { margin-top: 18px; color: ").append(muted).append("; }\n");
        css.append(".backlinks-title { font-size: ").append(size - 2).append("px; font-weight: bold; color: ")
                .append(muted).append("; margin-bottom: 4px; }\n");
        css.append(".message { margin-top: 60px; text-align: center; }\n");
        css.append(".message-title { font-size: ").append(size + 3).append("px; font-weight: bold; color: ")
                .append(fg).append("; margin-bottom: 4px; }\n");
        css.append(".message-hint { color: ").append(muted).append("; }\n");
        return css.toString();
    }
}
