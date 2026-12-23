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
package kb;

import static org.junit.Assert.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.InflaterInputStream;

import org.junit.Test;

import ghidra.framework.options.Options;
import ghidra.program.model.listing.Program;
import kb.embed.Embed;
import kb.mcp.ToolList;
import kb.model.KbPage;
import kb.model.KbReference;
import kb.storage.KbPageCodec;
import kb.subsystem.Subsystem;
import kb.subsystem.SubsystemService;
import kb.sync.MarkdownFrontmatter;

/**
 * What GhidraKB promises to keep until 2.0 (see "What has to stay compatible" in
 * CONTRIBUTING.md), against what's recorded in src/test/resources/compatibility.
 *
 * <p>If one of these fails, something other people's programs, files, scripts or
 * agents depend on isn't the same any more. Adding to it is fine: copy the file the
 * message names over the recorded one. If something was changed or taken away,
 * change the code back instead.
 */
public class CompatibilityTest {

    private static final File RECORDED = new File("src/test/resources/compatibility");
    private static final File NOW = new File("build/compatibility");

    @Test
    public void scripts() throws Exception {
        List<String> lines = new ArrayList<>();
        for (Class<?> c : List.of(kb.api.KnowledgeBase.class, kb.api.Page.class, kb.api.PageVersion.class,
                kb.api.Subsystem.class)) {
            lines.add(c.getName());
            TreeSet<String> methods = new TreeSet<>();
            for (Method m : c.getDeclaredMethods()) {
                if (Modifier.isPublic(m.getModifiers()) && !m.isSynthetic()) {
                    methods.add("  " + m.toGenericString().replace(c.getName() + ".", "").replace("java.lang.", "")
                            .replace("java.util.", ""));
                }
            }
            lines.addAll(methods);
        }
        check("scripts.txt", String.join("\n", lines) + "\n");
    }

    @Test
    public void agentTools() throws Exception {
        check("agent-tools.txt", ToolList.describe());
    }

    /** What's written into a program, and so what older releases have to read. */
    @Test
    public void storedInPrograms() throws Exception {
        try (TestProgram t = new TestProgram()) {
            PageService pages = new PageService(t.program);
            KbPage boot = pages.createPage("Boot", null, "ann", "Starts at [[function:main]].\n\u4e2d \"quoted\"");
            pages.setTags(boot, List.of("status/done", "net"), "ann");
            KbPage keys = pages.createPage("Keys", boot.getId(), "ann", "First.");
            pages.saveBody(keys, "Second.", "ben");
            pages.saveAsTemplate(keys, "Driver", null, "ann");
            new SubsystemService(t.program).create(Subsystem.create("Network", "Frames in and out", 2)
                    .adding(List.of(new Subsystem.Member(Subsystem.MemberKind.FUNCTION, "00401400", "uart_send"))));
            check("stored.txt", stored(t.program, List.of(boot.getId(), keys.getId())));
        }
    }

    /** Each option's name and value, with ids and times replaced by what they are. */
    private static String stored(Program program, List<String> known) throws Exception {
        Map<String, String> ids = new LinkedHashMap<>();
        known.forEach(id -> ids.put(id, "<page " + (ids.size() + 1) + ">"));
        List<String> lines = new ArrayList<>();
        for (String list : program.getOptionsNames()) {
            Options options = program.getOptions(list);
            for (String name : options.getOptionNames()) {
                if (name.startsWith("kb.")) {
                    String value = String.valueOf(options.getObject(name, null));
                    if (name.startsWith("kb.history.")) {
                        value = "packed " + unpacked(value.substring(1));
                        name = name.replaceFirst("-([bq])[0-9a-f]+$", "-$1<number>");
                    }
                    String line = list + " | " + name + " = " + value;
                    lines.add(escaped(replaceIds(line, ids).replaceAll("\\b1[0-9]{12}\\b", "<time>")));
                }
            }
        }
        lines.sort(null);
        return String.join("\n", lines) + "\n";
    }

    private static String unpacked(String value) throws Exception {
        try (InflaterInputStream in = new InflaterInputStream(
                new ByteArrayInputStream(Base64.getDecoder().decode(value)))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String replaceIds(String line, Map<String, String> ids) {
        Matcher m = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}").matcher(line);
        return m.replaceAll(r -> Matcher.quoteReplacement(ids.getOrDefault(r.group(), "<id>")));
    }

    private static String escaped(String s) {
        StringBuilder result = new StringBuilder();
        s.chars().forEach(c -> result.append(c < ' ' ? String.format("\\u%04x", c) : String.valueOf((char) c)));
        return result.toString();
    }

    /** What links and embeds in a page's text mean. */
    @Test
    public void links() throws Exception {
        StringBuilder now = new StringBuilder();
        for (String text : List.of("[[function:main]]", "[[function:Net::send|the sender]]", "[[address:00401000]]",
                "[[address:ram:00401000|here]]", "[[symbol:g_config]]", "[[datatype:/net/Frame]]", "[[bookmark:Boot]]",
                "[[page:Boot sequence]]", "[[page:Boot sequence|start]]", "[[main]]", "[[nothing:main]]")) {
            KbPage page = new KbPage("Test", null, "ann");
            page.setMarkdownBody(text);
            KbPageCodec.extractReferences(page);
            now.append(text).append(" -> ").append(page.getReferences().stream()
                    .map(r -> r.getType() + " " + r.getTarget() + " " + r.getLabel()).toList()).append('\n');
        }
        for (String text : List.of("![[decompile:main]]", "![[decompile:main|20]]", "![[disasm:00401000|8]]",
                "![[struct:/net/Frame]]", "![[page:Boot]]")) {
            Embed e = Embed.parse(text);
            now.append(text).append(" -> ").append(e == null ? "nothing" : e.kind() + " " + e.target() + " " + e.limit())
                    .append('\n');
        }
        now.append("types: ").append(Arrays.toString(KbReference.Type.values())).append('\n');
        check("links.txt", now.toString());
    }

    /** A page in a synced folder. */
    @Test
    public void syncedFiles() throws Exception {
        MarkdownFrontmatter page = new MarkdownFrontmatter();
        page.id = "11111111-2222-3333-4444-555555555555";
        page.tags = List.of("status/done", "net", "needs: care");
        page.created = "2026-01-01T00:00:00Z";
        page.modified = "2026-01-02T00:00:00Z";
        page.modifiedBy = "ann";
        page.body = "# Boot\n\nStarts at [[function:main]].\n";
        check("synced-page.md", page.render());
        MarkdownFrontmatter read = MarkdownFrontmatter.parse(recorded("synced-page.md"));
        assertEquals(page.id + page.tags + page.created + page.modified + page.modifiedBy + page.body,
                read.id + read.tags + read.created + read.modified + read.modifiedBy + read.body);
    }

    /** Someone's own choices would be lost with the names. */
    @Test
    public void toolOptions() {
        assertEquals("Knowledge Base: Page Statuses, Knowledge Discovery, Render Mermaid Diagrams, Live Embeds, "
                + "Margin Icons", KbOptions.CATEGORY + ": " + String.join(", ", KbOptions.STATUSES,
                        KbOptions.DISCOVERY, KbOptions.MERMAID, KbOptions.EMBEDS, KbOptions.MARGIN_ICONS));
    }

    private static String recorded(String name) throws Exception {
        return Files.readString(new File(RECORDED, name).toPath()).replace("\r\n", "\n");
    }

    private static void check(String name, String now) throws Exception {
        File actual = new File(NOW, name);
        NOW.mkdirs();
        Files.writeString(actual.toPath(), now);
        assertEquals("Not as recorded. If you only added something, copy " + actual + " to " + RECORDED
                + "; see this class.", new File(RECORDED, name).isFile() ? recorded(name) : "", now);
    }
}
