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
package kb.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

/**
 * Parsing/rendering tests for the synced-file frontmatter. A bug here means
 * a user's Obsidian edits get misread -- e.g. tags silently dropped, or a
 * page's id lost so it re-imports as a duplicate.
 */
public class MarkdownFrontmatterTest {

    @Test
    public void parsesAllFields() {
        String content = "---\n"
                + "id: abc-123\n"
                + "tags: [Untriaged, net]\n"
                + "created: 2026-06-20T14:32:00Z\n"
                + "modified: 2026-06-21T09:15:00Z\n"
                + "modifiedBy: alice\n"
                + "---\n"
                + "Body line one.\nBody line two.";

        MarkdownFrontmatter fm = MarkdownFrontmatter.parse(content);

        assertEquals("abc-123", fm.id);
        assertEquals(Arrays.asList("Untriaged", "net"), fm.tags);
        assertEquals("2026-06-20T14:32:00Z", fm.created);
        assertEquals("2026-06-21T09:15:00Z", fm.modified);
        assertEquals("alice", fm.modifiedBy);
        assertEquals("Body line one.\nBody line two.", fm.body);
    }

    @Test
    public void renderParseRoundTrip() {
        MarkdownFrontmatter fm = new MarkdownFrontmatter();
        fm.id = "id-9";
        fm.tags = Arrays.asList("a", "b c");
        fm.created = "2026-01-01T00:00:00Z";
        fm.modified = "2026-01-02T00:00:00Z";
        fm.modifiedBy = "bob";
        fm.body = "Some [[address:00401000|x]] content\n\n## Head";

        MarkdownFrontmatter back = MarkdownFrontmatter.parse(fm.render());

        assertEquals(fm.id, back.id);
        assertEquals(fm.tags, back.tags);
        assertEquals(fm.created, back.created);
        assertEquals(fm.modified, back.modified);
        assertEquals(fm.modifiedBy, back.modifiedBy);
        assertEquals(fm.body, back.body);
    }

    @Test
    public void acceptsObsidianBlockStyleTagList() {
        String content = "---\n"
                + "id: x\n"
                + "tags:\n"
                + "  - one\n"
                + "  - two\n"
                + "---\n"
                + "body";

        MarkdownFrontmatter fm = MarkdownFrontmatter.parse(content);
        assertEquals(Arrays.asList("one", "two"), fm.tags);
    }

    @Test
    public void noFrontmatterTreatsEverythingAsBody() {
        String content = "Just a note with no frontmatter.\nSecond line.";
        MarkdownFrontmatter fm = MarkdownFrontmatter.parse(content);

        assertNull(fm.id);
        assertTrue(fm.tags.isEmpty());
        assertEquals(content, fm.body);
    }

    @Test
    public void unterminatedFrontmatterIsTreatedAsBody() {
        // An opening --- with no closing --- must not swallow the note.
        String content = "---\nid: x\nsome body that never closes the block";
        MarkdownFrontmatter fm = MarkdownFrontmatter.parse(content);

        assertNull(fm.id);
        assertEquals(content, fm.body);
    }

    @Test
    public void unrecognizedKeysAreIgnoredNotFatal() {
        String content = "---\n"
                + "id: x\n"
                + "customField: whatever\n"
                + "tags: [t]\n"
                + "---\n"
                + "body";

        MarkdownFrontmatter fm = MarkdownFrontmatter.parse(content);
        assertEquals("x", fm.id);
        assertEquals(Arrays.asList("t"), fm.tags);
    }

    @Test
    public void quotedValuesAreUnquoted() {
        String content = "---\nid: \"quoted-id\"\nmodifiedBy: 'carol'\n---\nb";
        MarkdownFrontmatter fm = MarkdownFrontmatter.parse(content);
        assertEquals("quoted-id", fm.id);
        assertEquals("carol", fm.modifiedBy);
    }

    @Test
    public void emptyTagListParsesToNoTags() {
        String content = "---\nid: x\ntags: []\n---\nbody";
        MarkdownFrontmatter fm = MarkdownFrontmatter.parse(content);
        assertTrue(fm.tags.isEmpty());
    }

    @Test
    public void nullContentIsSafe() {
        MarkdownFrontmatter fm = MarkdownFrontmatter.parse(null);
        assertNull(fm.id);
        assertEquals("", fm.body);
    }
}
