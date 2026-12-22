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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import kb.model.PageTemplates.Context;
import kb.model.PageTemplates.Template;
import kb.storage.KbPageCodec;
import org.junit.Test;

import java.util.List;

/** The user's own templates: which pages they are, and filling them in. */
public class UserTemplatesTest {

    private static final Context CTX =
            new Context("parse_header", "00401000", "2026-12-22", "My page", "fw.bin", "nick");

    private static KbPage page(String id, String title, String parentId) {
        KbPage p = new KbPage(title, parentId, "me");
        p.setId(id);
        return p;
    }

    @Test
    public void splitTakesTheWholeFolder() {
        KbPage a = page("a", "A", null);
        KbPage t = page("t", "Crypto", UserTemplates.FOLDER_ID);
        KbPage deep = page("d", "Deep", "t");
        KbPage orphan = page("o", "Orphan", "nowhere");
        UserTemplates.Split s = UserTemplates.split(List.of(deep, a, t, UserTemplates.newFolder(), orphan));
        assertEquals(List.of(a, orphan), s.pages());
        assertEquals(3, s.templates().size());
        assertTrue(s.templates().contains(deep));
    }

    @Test
    public void splitSurvivesParentCycles() {
        KbPage x = page("x", "X", "y");
        KbPage y = page("y", "Y", "x");
        UserTemplates.Split s = UserTemplates.split(List.of(x, y, UserTemplates.newFolder()));
        assertEquals(List.of(x, y), s.pages());
        assertEquals(1, s.templates().size());
    }

    @Test
    public void theFolderIsTheSameWhoeverMakesIt() {
        assertEquals(KbPageCodec.encode(UserTemplates.newFolder()), KbPageCodec.encode(UserTemplates.newFolder()));
    }

    @Test
    public void placeholdersAreFilledIn() {
        assertEquals("# My page by nick, 2026-12-22 [[function:parse_header]] [[address:00401000]] fw.bin",
                UserTemplates.fill("# {{title}} by {{ user }}, {{DATE}} [[function:{{function}}]] "
                        + "[[address:{{address}}]] {{program}}", CTX));
        assertEquals("{{other}} {x} $1", UserTemplates.fill("{{other}} {x} $1", CTX));
        assertEquals("[[function:]]", UserTemplates.fill("[[function:{{function}}]]",
                new Context(null, null, "2026-12-22", "t", "p", "u")));
        assertEquals("$1\\", UserTemplates.fill("{{title}}", CTX.withTitle("$1\\")));
    }

    @Test
    public void ownTemplatesReplaceBuiltInsOfTheSameName() {
        KbPage mine = page("m", "function ANALYSIS", UserTemplates.FOLDER_ID);
        mine.setMarkdownBody("mine: {{function}}");
        mine.setTags(List.of("re", "status/in-progress"));
        KbPage other = page("z", "Protocol", UserTemplates.FOLDER_ID);
        List<Template> choices = UserTemplates.choices(List.of(UserTemplates.newFolder(), other, mine));
        assertEquals(List.of("Blank page", "function ANALYSIS", "Data structure", "Vulnerability finding",
                "Investigation log", "Protocol"), choices.stream().map(Template::name).toList());
        Template t = UserTemplates.find(choices, "Function analysis");
        assertEquals("mine: parse_header", t.render(CTX));
        assertEquals(List.of("re", "status/in-progress"), t.tags());
        assertTrue(t.description().contains("tagged re."));
        assertEquals("parse_header", PageTemplates.suggestedTitle(t, CTX));
        assertNull(UserTemplates.find(choices, null));
    }

    @Test
    public void aTemplateMadeFromAnotherKeepsItsPlaceholders() {
        assertTrue(PageTemplates.FUNCTION.render(UserTemplates.placeholders()).contains("[[function:{{function}}]]"));
        assertTrue(PageTemplates.LOG.render(UserTemplates.placeholders()).contains("### {{date}}"));
        assertEquals("{{title}}", UserTemplates.fill("{{title}}", UserTemplates.placeholders()));
        assertTrue(UserTemplates.hasPlaceholder("{{function}}"));
        assertFalse(UserTemplates.hasPlaceholder("{{x}}"));
    }
}
