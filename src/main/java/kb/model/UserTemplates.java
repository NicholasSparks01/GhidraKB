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

import kb.model.PageTemplates.Context;
import kb.model.PageTemplates.Template;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The user's own page templates: the pages under a "Templates" folder page,
 * which are kept out of the Knowledge Base proper (search, dashboard, graph,
 * mentions...) and offered when a new page is made.
 *
 * The folder has a fixed id and is always created with the same contents, so
 * two people who each add their first template to the same program end up
 * with one folder after a merge, not two (and not a conflict).
 *
 * A template's body can hold placeholders, filled in when a page is made
 * from it: {@code {{title}}}, {@code {{date}}}, {@code {{function}}},
 * {@code {{address}}}, {@code {{program}}} and {@code {{user}}}. Any other
 * text in double braces is left as it is.
 */
public final class UserTemplates {

    public static final String FOLDER_ID = "kb-templates";
    private static final String FOLDER_TITLE = "Templates";
    /** 2026-01-01, for a folder page that's the same whoever makes it. */
    private static final long FOLDER_CREATED = 1_767_225_600_000L;

    private static final Pattern PLACEHOLDER =
            Pattern.compile("\\{\\{\\s*(title|date|function|address|program|user)\\s*}}", Pattern.CASE_INSENSITIVE);

    /** Stored pages, sorted into the Knowledge Base's own and the templates
     *  folder with everything in it. */
    public record Split(List<KbPage> pages, List<KbPage> templates) {
    }

    private UserTemplates() {
    }

    /** The templates folder page, as it's first created. */
    public static KbPage newFolder() {
        KbPage folder = new KbPage();
        folder.setId(FOLDER_ID);
        folder.setTitle(FOLDER_TITLE);
        folder.setParentId("");
        folder.setSortOrder(1_000_000); // after the pages
        folder.setCreatedAt(FOLDER_CREATED);
        folder.setLastModifiedAt(FOLDER_CREATED);
        folder.setLastModifiedBy("GhidraKB");
        folder.setMarkdownBody("Each page under this one is a template for new pages. Its tags and status "
                + "are copied too.\n\nThese are filled in when a page is made from it:\n\n"
                + "| Write | For |\n|---|---|\n"
                + "| `{{title}}` | the new page's title |\n"
                + "| `{{date}}` | today's date |\n"
                + "| `{{function}}` | the function at the cursor, as in `[[function:{{function}}]]` |\n"
                + "| `{{address}}` | the cursor's address, as in `[[address:{{address}}]]` |\n"
                + "| `{{program}}` | the program's name |\n"
                + "| `{{user}}` | your user name |\n\n"
                + "A template with the same name as a built-in one is used instead of it.\n");
        return folder;
    }

    public static Split split(List<KbPage> stored) {
        Map<String, KbPage> byId = KbPage.indexById(stored);
        if (!byId.containsKey(FOLDER_ID)) {
            return new Split(stored, List.of());
        }
        Map<String, Boolean> known = new HashMap<>();
        List<KbPage> pages = new ArrayList<>();
        List<KbPage> templates = new ArrayList<>();
        for (KbPage p : stored) {
            (inFolder(p, byId, known) ? templates : pages).add(p);
        }
        return new Split(pages, templates);
    }

    /** Whether the page is the templates folder or anywhere under it. */
    private static boolean inFolder(KbPage page, Map<String, KbPage> byId, Map<String, Boolean> known) {
        List<String> trail = new ArrayList<>();
        KbPage p = page;
        boolean result = false;
        while (p != null && !trail.contains(p.getId())) {
            if (p.getId().equals(FOLDER_ID)) {
                result = true;
                break;
            }
            Boolean settled = known.get(p.getId());
            if (settled != null) {
                result = settled;
                break;
            }
            trail.add(p.getId());
            p = p.isRoot() ? null : byId.get(p.getParentId());
        }
        for (String id : trail) {
            known.put(id, result);
        }
        return result;
    }

    /** Everything a new page can start from: the built-in templates (each
     *  replaced by the user's template of the same name, if there is one),
     *  then the user's others by name. */
    public static List<Template> choices(List<KbPage> templatePages) {
        List<Template> own = new ArrayList<>();
        for (KbPage p : templatePages) {
            if (!FOLDER_ID.equals(p.getId())) {
                own.add(of(p));
            }
        }
        own.sort(Comparator.comparing(Template::name, String.CASE_INSENSITIVE_ORDER));
        List<Template> all = new ArrayList<>();
        for (Template builtIn : PageTemplates.ALL) {
            Template replacement = find(own, builtIn.name());
            all.add(replacement == null ? builtIn : replacement);
            own.remove(replacement);
        }
        all.addAll(own);
        return all;
    }

    /** The template with this name (ignoring case), or null. */
    public static Template find(List<Template> templates, String name) {
        return templates.stream().filter(t -> t.name().equalsIgnoreCase(name)).findFirst().orElse(null);
    }

    static Template of(KbPage page) {
        String body = page.getMarkdownBody() == null ? "" : page.getMarkdownBody();
        String title = page.getTitle() == null || page.getTitle().isBlank() ? "Untitled" : page.getTitle();
        List<String> tags = List.copyOf(page.getTags());
        List<String> shown = PageStatus.withoutStatus(tags);
        return new Template(title, "From this Knowledge Base's templates"
                + (shown.isEmpty() ? "." : ", tagged " + String.join(", ", shown) + "."),
                ctx -> fill(body, ctx), tags);
    }

    /** Fills in the placeholders; ones with nothing to fill in (no function
     *  at the cursor, say) become empty, as in {@code [[function:]]}. */
    public static String fill(String body, Context ctx) {
        Matcher m = PLACEHOLDER.matcher(body);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String value = switch (m.group(1).toLowerCase(Locale.ROOT)) {
                case "title" -> ctx.title();
                case "date" -> ctx.today();
                case "function" -> ctx.functionName();
                case "address" -> ctx.address();
                case "program" -> ctx.program();
                default -> ctx.user();
            };
            m.appendReplacement(out, Matcher.quoteReplacement(value == null ? "" : value));
        }
        return m.appendTail(out).toString();
    }

    /** Whether the text holds a placeholder: a link to one, in a template,
     *  isn't broken, just not filled in yet. */
    public static boolean hasPlaceholder(String text) {
        return text != null && text.contains("{{") && PLACEHOLDER.matcher(text).find();
    }

    /** What a template fills in when it's itself the start of a template:
     *  the placeholders, so they stay for later. */
    public static Context placeholders() {
        return new Context("{{function}}", "{{address}}", "{{date}}", "{{title}}", "{{program}}", "{{user}}");
    }
}
