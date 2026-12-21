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

import kb.discovery.Discovery;
import kb.discovery.DiscoveryService.FunctionInsight;
import kb.discovery.DiscoveryService.Related;
import kb.discovery.DiscoveryService.TypeUse;
import kb.model.KbPage;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * HTML for the "Around this function" section: the function's own pages
 * (or a link to start one), the documented functions it calls and that
 * call it, the documented data types it uses, and the calls nobody has
 * documented yet. Links use the viewer's schemes: kb://page/&lt;id&gt;,
 * kb://address/&lt;addr&gt;, kb://datatype/&lt;path&gt; and kb-new://&lt;addr&gt;.
 */
public final class DiscoveryRenderer {

    private DiscoveryRenderer() {
    }

    public static String render(FunctionInsight in) {
        StringBuilder h = new StringBuilder();
        String entry = in.fn().entry().toString();
        if (in.hasPages()) {
            h.append("<div class='lead'>Documented in ").append(pages(in.pages())).append("</div>");
        } else {
            h.append("<div class='lead'>No page about this function yet. <a href='kb-new://").append(enc(entry))
                    .append("'>Document it&hellip;</a></div>");
        }
        boolean any = false;
        any |= related(h, "Calls documented functions", in.documentedCallees());
        any |= related(h, "Called by documented functions", in.documentedCallers());
        if (!in.documentedTypes().isEmpty()) {
            any = true;
            section(h, "Uses documented types");
            for (TypeUse t : in.documentedTypes()) {
                h.append("<div class='row'><a class='kb-datatype' href='kb://datatype/").append(enc(t.path()))
                        .append("'>").append(esc(t.name())).append("</a> <span class='muted'>&ndash;</span> ")
                        .append(pages(t.pages())).append("</div>");
            }
        }
        if (!in.undocumentedCallees().isEmpty()) {
            any = true;
            section(h, "Calls with no page");
            for (Discovery.Fn f : in.undocumentedCallees()) {
                String at = f.entry().toString();
                h.append("<div class='row'>").append(function(f)).append(" <a class='add' href='kb-new://")
                        .append(enc(at)).append("'>+ Page</a></div>");
            }
        }
        if (!any) {
            h.append("<div class='muted'>Nothing around it is documented yet.</div>");
        }
        return h.toString();
    }

    private static boolean related(StringBuilder h, String title, List<Related> list) {
        if (list.isEmpty()) {
            return false;
        }
        section(h, title);
        for (Related r : list) {
            h.append("<div class='row'>").append(function(r.fn())).append(" <span class='muted'>&ndash;</span> ")
                    .append(pages(r.pages())).append("</div>");
        }
        return true;
    }

    private static void section(StringBuilder h, String title) {
        h.append("<div class='h'>").append(esc(title)).append("</div>");
    }

    private static String function(Discovery.Fn f) {
        return "<a class='kb-function' href='kb://address/" + enc(f.entry().toString()) + "'>" + esc(f.name())
                + "</a>";
    }

    private static String pages(List<KbPage> pages) {
        StringBuilder s = new StringBuilder();
        int shown = Math.min(pages.size(), 3);
        for (int i = 0; i < shown; i++) {
            if (i > 0) {
                s.append(", ");
            }
            KbPage p = pages.get(i);
            s.append("<a class='page' href='kb://page/").append(enc(p.getId())).append("'>").append(esc(p.getTitle()))
                    .append("</a>");
        }
        if (pages.size() > shown) {
            s.append(" <span class='muted'>+").append(pages.size() - shown).append("</span>");
        }
        return s.toString();
    }

    /** The section's stylesheet, from the current theme. */
    public static String css() {
        java.awt.Font f = KbTheme.uiFont();
        StringBuilder css = new StringBuilder();
        css.append("body { font-family: '").append(f.getFamily()).append("'; font-size: ").append(f.getSize())
                .append("pt; color: ").append(KbTheme.hex(KbTheme.foreground()))
                .append("; margin-left: 4px; margin-right: 6px; margin-top: 2px; }\n");
        css.append("a { color: ").append(KbTheme.hex(KbTheme.accent())).append("; text-decoration: none; }\n");
        for (kb.model.KbReference.Type t : List.of(kb.model.KbReference.Type.FUNCTION,
                kb.model.KbReference.Type.DATATYPE)) {
            css.append("a.kb-").append(t.name().toLowerCase()).append(" { color: ")
                    .append(KbTheme.hex(KbTheme.linkForeground(t))).append("; background-color: ")
                    .append(KbTheme.hex(KbTheme.linkBackground(t))).append("; }\n");
        }
        css.append(".muted { color: ").append(KbTheme.hex(KbTheme.muted())).append("; }\n");
        css.append(".lead { margin-bottom: 4px; }\n");
        css.append(".h { color: ").append(KbTheme.hex(KbTheme.muted()))
                .append("; font-weight: bold; margin-top: 6px; margin-bottom: 1px; }\n");
        css.append(".row { margin-top: 1px; }\n");
        return css.toString();
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
