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

import kb.embed.EmbedContent;
import kb.embed.EmbedContent.Span;
import kb.embed.EmbedContent.Style;
import kb.model.KbReference;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/** An embed's HTML: a heading that links to what's shown, over its code or
 *  fields; or, inside a code block, just the text. */
final class EmbedHtml {

    private EmbedHtml() {
    }

    static String block(EmbedContent content) {
        StringBuilder html = new StringBuilder("<div class='embed'><div class='embed-title'>");
        if (content.link() == null) {
            html.append("<b>").append(escape(content.title())).append("</b>");
        } else {
            boolean broken = content.problem() != null;
            html.append("<a class='").append(broken ? "kb-link-broken"
                    : "kb-" + content.link().getType().name().toLowerCase(Locale.ROOT))
                    .append("' href='").append(href(content.link())).append("'>")
                    .append(escape(content.title())).append("</a>");
        }
        if (!content.detail().isEmpty()) {
            html.append("&nbsp; ").append(escape(content.detail()));
        }
        html.append("</div>");
        if (content.pending()) {
            return html.append("<div class='embed-note'>Reading it from the program\u2026</div></div>").toString();
        }
        if (content.problem() != null) {
            return html.append("<div class='embed-note'>").append(escape(content.problem()))
                    .append("</div></div>").toString();
        }
        if (content.columns() == null) {
            html.append("<pre>").append(lines(content.rows())).append("</pre>");
        } else if (content.rows().isEmpty()) {
            html.append("<div class='embed-note'>It has no fields.</div>");
        } else {
            table(html, content);
        }
        if (content.more() > 0) {
            html.append("<div class='embed-note'>").append(more(content)).append("</div>");
        }
        return html.append("</div>").toString();
    }

    /** The content's text for inside a {@code <pre>}. */
    static String inCode(EmbedContent content) {
        if (content.pending()) {
            return comment("Reading " + content.title() + " from the program\u2026");
        }
        if (content.problem() != null) {
            return comment(content.title() + ": " + content.problem());
        }
        return lines(content.alignedRows()) + (content.more() > 0 ? comment(more(content)) : "");
    }

    private static String comment(String text) {
        return "<span class='code-comment'>" + escape("// " + text) + "</span>\n";
    }

    private static String more(EmbedContent content) {
        return content.more() + (content.more() == 1 ? " more line. " : " more lines. ")
                + "Add |" + (content.rows().size() + content.more()) + " to the embed to show everything.";
    }

    private static void table(StringBuilder html, EmbedContent content) {
        // A column nobody filled in (comments, usually) is only clutter.
        boolean[] used = new boolean[content.columns().size()];
        for (List<Span> row : content.rows()) {
            for (int c = 0; c < row.size(); c++) {
                used[c] |= !row.get(c).text().isBlank();
            }
        }
        html.append("<table cellspacing='0' cellpadding='4'><tr>");
        for (int c = 0; c < used.length; c++) {
            if (used[c]) {
                html.append("<th>").append(content.columns().get(c)).append("</th>");
            }
        }
        html.append("</tr>");
        for (List<Span> row : content.rows()) {
            html.append("<tr>");
            for (int c = 0; c < row.size(); c++) {
                if (used[c]) {
                    boolean prose = row.get(c).style() == Style.COMMENT;
                    html.append("<td>").append(prose ? "" : "<code>").append(span(row.get(c)))
                            .append(prose ? "" : "</code>").append("</td>");
                }
            }
            html.append("</tr>");
        }
        html.append("</table>");
    }

    private static String lines(List<List<Span>> rows) {
        StringBuilder html = new StringBuilder();
        for (List<Span> row : rows) {
            for (Span s : row) {
                html.append(span(s));
            }
            html.append('\n');
        }
        return html.toString();
    }

    private static String span(Span s) {
        String text = escape(s.text());
        if (s.link() != null) {
            return "<a class='code' href='" + href(s.link()) + "'>" + text + "</a>";
        }
        return s.style() == Style.PLAIN ? text
                : "<span class='code-" + s.style().name().toLowerCase(Locale.ROOT) + "'>" + text + "</span>";
    }

    static String href(KbReference ref) {
        return "kb://" + ref.getType().name().toLowerCase(Locale.ROOT) + "/"
                + URLEncoder.encode(ref.getTarget(), StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String escape(String s) {
        return MarkdownRenderer.escapeHtml(s);
    }

    static void appendStyles(StringBuilder css, int size) {
        String muted = KbTheme.hex(KbTheme.muted());
        css.append(".embed { margin-top: 8px; margin-bottom: 8px; }\n");
        css.append(".embed-title { font-size: ").append(size - 1).append("px; color: ").append(muted)
                .append("; margin-bottom: 3px; }\n");
        css.append(".embed-note { font-size: ").append(size - 1).append("px; color: ").append(muted)
                .append("; margin-top: 2px; }\n");
        css.append(".embed pre { margin-top: 0px; margin-bottom: 0px; }\n");
        css.append(".embed table { margin-top: 0px; margin-bottom: 0px; }\n");
        css.append(".embed td code { background-color: ").append(KbTheme.hex(KbTheme.background())).append("; }\n");
        color(css, "code-keyword", KbTheme.hex(KbTheme.hueStrong(212)));
        color(css, "code-comment", KbTheme.hex(KbTheme.hueStrong(135)));
        color(css, "code-type", KbTheme.hex(KbTheme.hueStrong(272)));
        color(css, "code-function", KbTheme.hex(KbTheme.hueStrong(190)));
        color(css, "code-constant", KbTheme.hex(KbTheme.hueStrong(22)));
        color(css, "code-global", KbTheme.hex(KbTheme.hueStrong(168)));
        color(css, "code-address", muted);
        css.append("a.code { color: ").append(KbTheme.hex(KbTheme.hueStrong(190)))
                .append("; text-decoration: none; }\n");
    }

    private static void color(StringBuilder css, String name, String hex) {
        css.append('.').append(name).append(" { color: ").append(hex).append("; }\n");
    }
}
