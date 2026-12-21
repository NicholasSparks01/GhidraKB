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
 *   [[type:target|label]] kb-links (rendered as <a href="kb://type/target">,
 *                         with the target URL-encoded; links the caller
 *                         reports as broken get class 'kb-link-broken')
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
            content = "<p class='empty-page'><i>(empty page -- double-click to start writing)</i></p>";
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
            String label = m.group(3) != null ? m.group(3) : (type + ": " + target);
            String rawTarget = unescapeHtml(target);
            sb.append("<a class='")
                .append(isBrokenLink(type, rawTarget) ? "kb-link-broken" : "kb-link")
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
        result = result.replaceAll("`([^`]+)`",
                "<code style='background:#f0f0f0;'>$1</code>");
        return result;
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

    private String buildPage(String content) {
        return """
    <html>
    <head>
    <style>
    body {
        margin: 0;
        padding: 0;
        background: #1a1a1a;
        color: #d4d4d4;
        font-family: "Segoe UI", Arial, sans-serif;
        font-size: 12px;
        line-height: 1.65;
    }

    .container {
        max-width: 1100px;
        margin: 0 auto;
        padding: 20px;
    }

    /* Headings */

    h1 {
        color: #ffffff;
        font-size: 28px;
        font-weight: 600;
        margin-top: 0;
        margin-bottom: 16px;
        border-bottom: 2px solid #3b82f6;
        padding-bottom: 6px;
    }

    h2 {
        color: #ffffff;
        font-size: 22px;
        font-weight: 600;
        margin-top: 24px;
        margin-bottom: 12px;
        border-bottom: 1px solid #404040;
        padding-bottom: 4px;
    }

    h3 {
        color: #f0f0f0;
        font-size: 18px;
        margin-top: 20px;
        margin-bottom: 8px;
    }

    /* Paragraphs */

    p {
        margin: 10px 0;
    }

    /* Links */

    a {
        color: #60a5fa;
        text-decoration: none;
    }

    a:hover {
        text-decoration: underline;
    }

    /* KB Links */

    .kb-link {
        background: #1e3a5f;
        color: #bfdbfe !important;
        padding: 2px 6px;
        border-radius: 4px;
        text-decoration: none;
        font-size: 11px;
        border: 1px solid #2563eb;
    }

    .kb-link:hover {
        background: #2563eb;
        text-decoration: none;
    }

    /* A kb-link whose target isn't in this program (renamed or deleted) */

    .kb-link-broken {
        background: #3f1d1d;
        color: #fca5a5 !important;
        padding: 2px 6px;
        font-size: 11px;
        border: 1px solid #b91c1c;
        text-decoration: line-through;
    }

    /* Lists */

    ul, ol {
        margin-top: 8px;
        margin-bottom: 8px;
        padding-left: 24px;
    }

    li {
        margin: 4px 0;
    }

    /* Inline code */

    code {
        background: #2d2d2d;
        color: #fca5a5;
        padding: 2px 5px;
        border-radius: 4px;
        font-family: Consolas, "Courier New", monospace;
        font-size: 11px;
    }

    /* Code blocks */

    pre {
        background: #111827;
        color: #e5e7eb;
        border: 1px solid #374151;
        border-left: 4px solid #3b82f6;
        border-radius: 6px;
        padding: 12px;
        margin: 14px 0;
        overflow-x: auto;
        font-family: Consolas, "Courier New", monospace;
        white-space: pre-wrap;
    }

    /* Blockquotes */

    blockquote {
        margin: 12px 0;
        padding: 8px 14px;
        border-left: 4px solid #6b7280;
        background: #222222;
        color: #cfcfcf;
        font-style: italic;
    }

    /* Horizontal Rule */

    hr {
        border: none;
        border-top: 1px solid #404040;
        margin: 20px 0;
    }

    /* Empty Page */

    .empty-page {
        color: #9ca3af;
        font-style: italic;
    }

    /* Backlinks ("Linked from") */

    .backlinks {
        margin-top: 18px;
        color: #9ca3af;
        font-size: 11px;
    }

    .backlinks-title {
        text-transform: uppercase;
        letter-spacing: 0.5px;
        font-weight: 600;
        color: #9ca3af;
        margin-bottom: 6px;
    }

    </style>
    </head>
    <body>
    <div class='container'>
    """ + content + """
    </div>
    </body>
    </html>
    """;
    }
}
