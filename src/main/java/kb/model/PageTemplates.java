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
package kb.model;

import java.time.LocalDate;
import java.util.List;

/**
 * Starting points for new pages. Each template is plain markdown, filled
 * in with what's known when the page is made: the function at the
 * Listing/Decompiler cursor (if any) and today's date. These are the
 * built-in ones; see {@link UserTemplates} for the user's own.
 */
public final class PageTemplates {

    /** What a template can fill in. {@code functionName} and
     *  {@code address} may be null (no program cursor, or not in a
     *  function). */
    public record Context(String functionName, String address, String today, String title, String program,
            String user) {

        public Context(String functionName, String address, LocalDate today) {
            this(functionName, address, today.toString(), "", "", "");
        }

        public Context withTitle(String newTitle) {
            return new Context(functionName, address, today, newTitle, program, user);
        }
    }

    /** A template: its menu name, a one-line description, its body, and the
     *  tags it gives a page. */
    public record Template(String name, String description, Body body, List<String> tags) {
        public Template(String name, String description, Body body) {
            this(name, description, body, List.of());
        }

        public String render(Context ctx) {
            return body.render(ctx);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    @FunctionalInterface
    public interface Body {
        String render(Context ctx);
    }

    public static final Template BLANK = new Template("Blank page", "An empty page.", ctx -> "");

    public static final Template FUNCTION = new Template("Function analysis",
            "What a function does, its inputs and outputs, and open questions.",
            ctx -> "**Function:** " + functionLink(ctx) + "  \n"
                    + "**Status:** in progress\n\n"
                    + "## Summary\n\nWhat it does, in a sentence or two.\n\n"
                    + "## Parameters and return value\n\n"
                    + "| Name | Type | Meaning |\n|---|---|---|\n| | | |\n\n"
                    + "## Behavior\n\n- \n\n"
                    + "## Callers and callees\n\n- \n\n"
                    + "## Open questions\n\n- [ ] \n");

    public static final Template STRUCT = new Template("Data structure",
            "A struct or buffer layout: fields, offsets and where it's used.",
            ctx -> "**Type:** [[datatype:]]  \n"
                    + "**Size:** 0x\n\n"
                    + "## Purpose\n\n\n"
                    + "## Layout\n\n"
                    + "| Offset | Field | Type | Notes |\n|--:|---|---|---|\n| 0x00 | | | |\n\n"
                    + "## Where it's used\n\n- " + functionLink(ctx) + "\n\n"
                    + "## Open questions\n\n- [ ] \n");

    public static final Template VULN = new Template("Vulnerability finding",
            "A bug: where it is, how it's reached, impact and a fix.",
            ctx -> "**Location:** " + locationLink(ctx) + "  \n"
                    + "**Severity:** \n"
                    + "**Status:** suspected\n\n"
                    + "## Summary\n\n\n"
                    + "## Root cause\n\n\n"
                    + "## Reaching it\n\nInput or state needed to get here.\n\n"
                    + "## Impact\n\n\n"
                    + "## Proof of concept\n\n```\n```\n\n"
                    + "## Fix\n\n\n"
                    + "## Todo\n\n- [ ] Confirm it's reachable\n- [ ] Write a proof of concept\n");

    public static final Template LOG = new Template("Investigation log",
            "Dated notes on an ongoing investigation, newest first.",
            ctx -> "## Goal\n\n\n"
                    + "## Log\n\n### " + ctx.today() + "\n\n- \n\n"
                    + "## Leads\n\n- [ ] \n");

    public static final List<Template> ALL = List.of(BLANK, FUNCTION, STRUCT, VULN, LOG);

    private PageTemplates() {
    }

    /** A title to suggest for a new page made from this template, or "". */
    public static String suggestedTitle(Template template, Context ctx) {
        if (template.name().equalsIgnoreCase(FUNCTION.name()) && ctx.functionName() != null) {
            return ctx.functionName();
        }
        return "";
    }

    private static String functionLink(Context ctx) {
        return ctx.functionName() != null ? "[[function:" + ctx.functionName() + "]]" : "[[function:]]";
    }

    private static String locationLink(Context ctx) {
        if (ctx.functionName() != null && ctx.address() != null) {
            return "[[function:" + ctx.functionName() + "]] at [[address:" + ctx.address() + "]]";
        }
        if (ctx.address() != null) {
            return "[[address:" + ctx.address() + "]]";
        }
        return functionLink(ctx);
    }
}
