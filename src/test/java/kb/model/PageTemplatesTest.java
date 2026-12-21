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
import static org.junit.Assert.assertTrue;

import kb.ui.MarkdownRenderer;
import org.junit.Test;

import java.time.LocalDate;

/** New-page templates. */
public class PageTemplatesTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
    private static final PageTemplates.Context IN_FUNCTION =
            new PageTemplates.Context("parse_header", "00401000", DAY);
    private static final PageTemplates.Context NOWHERE = new PageTemplates.Context(null, null, DAY);

    @Test
    public void blankIsEmpty() {
        assertEquals("", PageTemplates.BLANK.render(IN_FUNCTION));
    }

    @Test
    public void functionTemplateLinksTheCursorFunction() {
        String md = PageTemplates.FUNCTION.render(IN_FUNCTION);
        assertTrue(md.startsWith("**Function:** [[function:parse_header]]"));
        assertEquals("parse_header", PageTemplates.suggestedTitle(PageTemplates.FUNCTION, IN_FUNCTION));
        assertEquals("", PageTemplates.suggestedTitle(PageTemplates.FUNCTION, NOWHERE));
        assertEquals("", PageTemplates.suggestedTitle(PageTemplates.VULN, IN_FUNCTION));
    }

    @Test
    public void vulnTemplateLinksFunctionAndAddress() {
        assertTrue(PageTemplates.VULN.render(IN_FUNCTION)
                .contains("**Location:** [[function:parse_header]] at [[address:00401000]]"));
        assertTrue(PageTemplates.VULN.render(new PageTemplates.Context(null, "00402000", DAY))
                .contains("**Location:** [[address:00402000]]"));
    }

    @Test
    public void logTemplateIsDated() {
        assertTrue(PageTemplates.LOG.render(NOWHERE).contains("### 2026-12-20"));
    }

    @Test
    public void everyTemplateRendersWithoutACursor() {
        for (PageTemplates.Template t : PageTemplates.ALL) {
            String md = t.render(NOWHERE);
            // Placeholder links stay unfilled rather than naming "null".
            assertTrue(t.name(), !md.contains("null"));
        }
    }

    @Test
    public void filledInLinksParse() {
        String html = new MarkdownRenderer().render(PageTemplates.VULN.render(IN_FUNCTION));
        assertTrue(html.contains("<a class='kb-function' href='kb://function/parse_header'>"));
        assertTrue(html.contains("<a class='kb-address' href='kb://address/00401000'>"));
    }

    @Test
    public void namedFallsBackToBlank() {
        assertEquals(PageTemplates.VULN, PageTemplates.named("Vulnerability finding"));
        assertEquals(PageTemplates.BLANK, PageTemplates.named("gone"));
    }
}
