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

import kb.dashboard.DashboardStats;
import kb.discovery.Discovery;
import kb.discovery.DiscoveryService;
import kb.model.KbPage;
import kb.model.PageStatus;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The dashboard as HTML for the page viewer: figures, status and tag
 * progress, open tasks, recent edits, broken links and (with Knowledge
 * Discovery on) the functions most worth documenting next. Links use the
 * viewer's schemes: kb://page/&lt;id&gt;, kb://address/&lt;addr&gt;,
 * kb-tag://, kb-status:// and kb-new:// (document a function).
 */
public final class DashboardRenderer {

    /** What's known about the program, computed in the background: null
     *  fields are still being worked out. */
    public record ProgramFacts(DiscoveryService.Coverage coverage, List<Discovery.Suggestion> next) {
        public static final ProgramFacts PENDING = new ProgramFacts(null, null);
    }

    private DashboardRenderer() {
    }

    public static String render(DashboardStats s, ProgramFacts facts, boolean discovery, long now) {
        StringBuilder h = new StringBuilder();
        tiles(h, s, facts);

        int total = s.pageCount();
        section(h, "Status", s.finished() + " of " + total + " finished");
        List<double[]> fractions = new ArrayList<>();
        List<String> colors = new ArrayList<>();
        for (DashboardStats.StatusCount c : s.statuses()) {
            if (c.pages() > 0) {
                fractions.add(new double[] { (double) c.pages() / total });
                colors.add(KbTheme.hex(KbTheme.statusColor(c.status())));
            }
        }
        if (s.withoutStatus() > 0) {
            fractions.add(new double[] { (double) s.withoutStatus() / total });
            colors.add(KbTheme.hex(KbTheme.subtle()));
        }
        h.append(bar(fractions, colors, 10));
        h.append("<p class='legend'>");
        for (DashboardStats.StatusCount c : s.statuses()) {
            h.append("<font color='").append(KbTheme.hex(KbTheme.statusColor(c.status()))).append("'>\u25CF</font> ");
            if (c.pages() > 0) {
                h.append("<a class='dash' href='kb-status://").append(enc(c.status().slug())).append("'>")
                        .append(esc(c.status().name())).append("</a>");
            } else {
                h.append("<span class='muted'>").append(esc(c.status().name())).append("</span>");
            }
            h.append(" <span class='muted'>").append(c.pages()).append("</span> &nbsp;&nbsp; ");
        }
        h.append("<span class='muted'>\u25CB No status ").append(s.withoutStatus()).append("</span></p>");

        if (!s.tags().isEmpty()) {
            section(h, "Tags", s.tags().size() + (s.tags().size() == 1 ? " tag" : " tags"));
            h.append("<table class='rows' width='100%' cellspacing='0' cellpadding='3'>");
            int shown = 0;
            for (DashboardStats.TagCount t : s.tags()) {
                if (++shown > 12) {
                    break;
                }
                double done = t.pages() == 0 ? 0 : (double) t.finished() / t.pages();
                h.append("<tr><td class='row' width='34%'><a class='dash' href='kb-tag://").append(enc(t.tag()))
                        .append("'><font color='").append(KbTheme.hex(KbTheme.tagForeground(t.tag()))).append("'>")
                        .append(esc(t.tag())).append("</font></a> <span class='muted'>").append(t.pages())
                        .append(t.pages() == 1 ? " page" : " pages").append("</span></td><td class='row' width='50%'>")
                        .append(progress(done, KbTheme.hex(KbTheme.tagForeground(t.tag()))))
                        .append("</td><td class='row' width='16%' align='right'><span class='muted'>")
                        .append(percent(done)).append(" done</span></td></tr>");
            }
            h.append("</table>");
        }

        if (s.tasks().total() > 0) {
            section(h, "Tasks", s.tasks().done() + " of " + s.tasks().total() + " done");
            h.append(progress((double) s.tasks().done() / s.tasks().total(), KbTheme.hex(KbTheme.hueStrong(135))));
            if (!s.openTaskPages().isEmpty()) {
                h.append("<table class='rows' width='100%' cellspacing='0' cellpadding='3'>");
                for (DashboardStats.PageTasks p : s.openTaskPages()) {
                    h.append("<tr><td class='row'>").append(pageLink(p.page())).append("</td>")
                            .append("<td class='row' align='right'><span class='muted'>").append(p.tasks().open())
                            .append(" open of ").append(p.tasks().total()).append("</span></td></tr>");
                }
                h.append("</table>");
            }
        }

        if (discovery) {
            section(h, "Worth documenting next", null);
            if (facts.next() == null) {
                h.append("<p class='muted'>Looking at the call graph\u2026</p>");
            } else if (facts.next().isEmpty()) {
                h.append("<p class='muted'>No suggestions: the program has no undocumented functions"
                        + " that anything references.</p>");
            } else {
                h.append("<table class='rows' width='100%' cellspacing='0' cellpadding='3'>");
                for (Discovery.Suggestion sug : facts.next()) {
                    String addr = sug.fn().entry().toString();
                    h.append("<tr><td class='row'><a class='kb-function' href='kb://address/").append(enc(addr))
                            .append("'>").append(esc(sug.fn().name())).append("</a><br><span class='muted'>")
                            .append(esc(sug.reason())).append("</span></td><td class='row' align='right'>")
                            .append("<a class='dash' href='kb-new://").append(enc(addr)).append("'>+ Page</a></td></tr>");
                }
                h.append("</table>");
            }
        }

        section(h, "Recently edited", null);
        h.append("<table class='rows' width='100%' cellspacing='0' cellpadding='3'>");
        for (KbPage p : s.recent()) {
            h.append("<tr><td class='row'>").append(pageLink(p)).append("</td><td class='row' align='right'>")
                    .append("<span class='muted'>").append(esc(p.getLastModifiedBy() == null ? "" : p.getLastModifiedBy()))
                    .append(" \u00b7 ").append(ago(p.getLastModifiedAt(), now)).append("</span></td></tr>");
        }
        h.append("</table>");

        if (!s.brokenPages().isEmpty()) {
            section(h, "Broken links", s.brokenLinkCount() + " in " + s.brokenPages().size()
                    + (s.brokenPages().size() == 1 ? " page" : " pages"));
            h.append("<table class='rows' width='100%' cellspacing='0' cellpadding='3'>");
            for (DashboardStats.PageBroken p : s.brokenPages()) {
                h.append("<tr><td class='row'>").append(pageLink(p.page())).append("</td><td class='row' align='right'>")
                        .append("<span class='broken'>").append(p.broken()).append(p.broken() == 1 ? " broken link" : " broken links")
                        .append("</span></td></tr>");
            }
            h.append("</table>");
        }
        return h.toString();
    }

    private static void tiles(StringBuilder h, DashboardStats s, ProgramFacts facts) {
        String coverage = facts.coverage() == null ? "\u2026"
                : facts.coverage().percent() + "%";
        String coverageNote = facts.coverage() == null ? "functions with pages"
                : facts.coverage().withPages() + " of " + facts.coverage().functions() + " functions have pages";
        h.append("<table class='tiles' width='100%' cellspacing='6' cellpadding='8'><tr>");
        tile(h, String.valueOf(s.pageCount()), s.pageCount() == 1 ? "page" : "pages",
                s.linkCount() + (s.linkCount() == 1 ? " link" : " links"));
        tile(h, percent(s.pageCount() == 0 ? 0 : (double) s.finished() / s.pageCount()), "finished",
                s.finished() + " of " + s.pageCount() + " pages");
        tile(h, String.valueOf(s.tasks().open()), s.tasks().open() == 1 ? "open task" : "open tasks",
                s.tasks().done() + " of " + s.tasks().total() + " done");
        tile(h, coverage, "coverage", coverageNote);
        h.append("</tr></table>");
    }

    private static void tile(StringBuilder h, String number, String label, String note) {
        h.append("<td class='tile' width='25%'><div class='tile-number'>").append(esc(number))
                .append("</div><div class='tile-label'>").append(esc(label)).append("</div><div class='tile-note'>")
                .append(esc(note)).append("</div></td>");
    }

    private static void section(StringBuilder h, String title, String note) {
        h.append("<div class='section'>").append(esc(title));
        if (note != null) {
            h.append(" <span class='section-note'>").append(esc(note)).append("</span>");
        }
        h.append("</div>");
    }

    /** A single progress bar: {@code fraction} (0..1) in {@code color}. */
    static String progress(double fraction, String color) {
        double f = Math.max(0, Math.min(1, fraction));
        List<double[]> parts = new ArrayList<>();
        List<String> colors = new ArrayList<>();
        parts.add(new double[] { f });
        colors.add(color);
        parts.add(new double[] { 1 - f });
        colors.add(KbTheme.hex(KbTheme.subtle()));
        return bar(parts, colors, 7);
    }

    /** A stacked bar: one cell per non-empty part, widths in percent. */
    static String bar(List<double[]> fractions, List<String> colors, int height) {
        StringBuilder b = new StringBuilder("<table class='bar' width='100%' cellspacing='0' cellpadding='0'><tr>");
        int used = 0;
        int cells = 0;
        for (int i = 0; i < fractions.size(); i++) {
            int pct = (int) Math.round(fractions.get(i)[0] * 100);
            if (i == fractions.size() - 1) {
                pct = 100 - used;
            }
            if (pct <= 0) {
                continue;
            }
            used += pct;
            cells++;
            b.append("<td class='bar' width='").append(pct).append("%' height='").append(height)
                    .append("' bgcolor='").append(colors.get(i)).append("'></td>");
        }
        if (cells == 0) {
            b.append("<td class='bar' width='100%' height='").append(height).append("' bgcolor='")
                    .append(KbTheme.hex(KbTheme.subtle())).append("'></td>");
        }
        return b.append("</tr></table>").toString();
    }

    private static String pageLink(KbPage p) {
        return "<a class='dash' href='kb://page/" + enc(p.getId()) + "'>" + esc(p.getTitle()) + "</a>";
    }

    static String percent(double fraction) {
        return Math.round(fraction * 100) + "%";
    }

    /** "just now", "5 minutes ago", "3 hours ago", "2 days ago", ... */
    static String ago(long then, long now) {
        if (then <= 0) {
            return "unknown";
        }
        long s = Math.max(0, (now - then) / 1000);
        if (s < 60) {
            return "just now";
        }
        long[] steps = { 60, 3600, 86400, 7 * 86400L, 30 * 86400L, 365 * 86400L };
        String[] names = { "minute", "hour", "day", "week", "month", "year" };
        for (int i = steps.length - 1; i >= 0; i--) {
            if (s >= steps[i]) {
                long n = s / steps[i];
                return n + " " + names[i] + (n == 1 ? "" : "s") + " ago";
            }
        }
        return "just now";
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Styles the dashboard adds to the page stylesheet. */
    static void appendStyles(StringBuilder css, int size) {
        String border = KbTheme.hex(KbTheme.border());
        String muted = KbTheme.hex(KbTheme.muted());
        String subtle = KbTheme.hex(KbTheme.subtle());
        css.append("table.tiles { border-width: 0; margin: 0px 0px 6px 0px; }\n");
        css.append("td.tile { border: 1px solid ").append(border).append("; background-color: ").append(subtle)
                .append("; vertical-align: top; }\n");
        css.append(".tile-number { font-size: ").append(size + 12).append("px; font-weight: bold; }\n");
        css.append(".tile-label { font-weight: bold; }\n");
        css.append(".tile-note { color: ").append(muted).append("; font-size: ").append(size - 1).append("px; }\n");
        css.append(".section { font-size: ").append(size + 2).append("px; font-weight: bold; margin-top: 18px;"
                + " margin-bottom: 6px; padding-bottom: 3px; border-bottom: 1px solid ").append(border).append("; }\n");
        css.append(".section-note { font-size: ").append(size - 1).append("px; font-weight: normal; color: ")
                .append(muted).append("; }\n");
        css.append("table.bar { border-width: 0; margin: 3px 0px 3px 0px; }\n");
        css.append("td.bar { border-width: 0; padding: 0; font-size: 1px; }\n");
        css.append("table.rows { border-width: 0; margin: 2px 0px 2px 0px; }\n");
        css.append("td.row { border-width: 0; border-bottom: 1px solid ").append(border).append("; padding: 4px 2px; }\n");
        css.append(".legend { margin-top: 4px; }\n");
        css.append(".muted { color: ").append(muted).append("; }\n");
        css.append(".broken { color: ").append(KbTheme.hex(KbTheme.brokenForeground())).append("; }\n");
        css.append("a.dash { color: ").append(KbTheme.hex(KbTheme.accent())).append("; text-decoration: none; }\n");
    }
}
