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

import kb.model.KbReference;
import kb.ui.KbTheme;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** Bits of HTML shared by the graph views' detail panels. */
final class KbHtml {

    private KbHtml() {
    }

    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    /** For a link's address. */
    static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    static String dec(String s) {
        return URLDecoder.decode(s, StandardCharsets.UTF_8);
    }

    static String link(String action, String argument, String text) {
        return "<a href=\"" + action + ":" + enc(argument) + "\">" + esc(text) + "</a>";
    }

    static String heading(String text) {
        return "<div class='h'>" + esc(text) + "</div>";
    }

    static String css() {
        java.awt.Font f = KbTheme.uiFont();
        StringBuilder css = new StringBuilder();
        css.append("body { font-family: '").append(f.getFamily()).append("'; font-size: ").append(f.getSize())
                .append("pt; color: ").append(KbTheme.hex(KbTheme.foreground()))
                .append("; margin-left: 10px; margin-right: 8px; margin-top: 6px; }\n");
        css.append("a { color: ").append(KbTheme.hex(KbTheme.accent())).append("; text-decoration: none; }\n");
        for (KbReference.Type t : KbReference.Type.values()) {
            css.append("a.kb-").append(t.name().toLowerCase()).append(" { color: ")
                    .append(KbTheme.hex(KbTheme.linkForeground(t))).append("; background-color: ")
                    .append(KbTheme.hex(KbTheme.linkBackground(t))).append("; }\n");
        }
        css.append(".title { font-size: ").append(f.getSize() + 3).append("pt; font-weight: bold; }\n");
        css.append(".muted { color: ").append(KbTheme.hex(KbTheme.muted())).append("; }\n");
        css.append(".hint { margin-top: 6px; color: ").append(KbTheme.hex(KbTheme.muted())).append("; }\n");
        css.append(".error { color: ").append(KbTheme.hex(KbTheme.error())).append("; }\n");
        css.append(".h { color: ").append(KbTheme.hex(KbTheme.muted()))
                .append("; font-weight: bold; margin-top: 10px; margin-bottom: 1px; }\n");
        css.append(".row { margin-top: 1px; }\n");
        css.append(".actions { margin-top: 6px; }\n");
        return css.toString();
    }
}
