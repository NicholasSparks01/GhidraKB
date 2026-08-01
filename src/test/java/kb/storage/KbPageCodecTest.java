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
package kb.storage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import kb.model.KbPage;
import kb.model.KbReference;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

/**
 * Round-trip and robustness tests for the page wire format. These are the
 * corruption-critical guarantees: if encode/decode ever lost a field or
 * desynced, a user's notes would silently change on the next load.
 */
public class KbPageCodecTest {

    private static KbPage page(String title, String parentId, String body,
            long created, long modified, String modifiedBy, int sortOrder, List<String> tags) {
        KbPage p = new KbPage();
        p.setId("id-1");
        p.setTitle(title);
        p.setParentId(parentId);
        p.setMarkdownBody(body);
        p.setCreatedAt(created);
        p.setLastModifiedAt(modified);
        p.setLastModifiedBy(modifiedBy);
        p.setSortOrder(sortOrder);
        p.setTags(tags);
        return p;
    }

    private static KbPage roundTrip(KbPage original) {
        KbPage decoded = new KbPage();
        decoded.setId(original.getId());
        KbPageCodec.decode(decoded, KbPageCodec.encode(original));
        return decoded;
    }

    @Test
    public void fullRoundTripPreservesEveryField() {
        KbPage original = page("Networking", "parent-9", "Body text here.",
                1000L, 2000L, "alice", 3, Arrays.asList("Untriaged", "net"));

        KbPage decoded = roundTrip(original);

        assertEquals("Networking", decoded.getTitle());
        assertEquals("parent-9", decoded.getParentId());
        assertEquals("Body text here.", decoded.getMarkdownBody());
        assertEquals(1000L, decoded.getCreatedAt());
        assertEquals(2000L, decoded.getLastModifiedAt());
        assertEquals("alice", decoded.getLastModifiedBy());
        assertEquals(3, decoded.getSortOrder());
        assertEquals(Arrays.asList("Untriaged", "net"), decoded.getTags());
    }

    @Test
    public void bodyMayContainSeparatorBytesWithoutDesync() {
        // The body is the last field, so even literal NUL bytes in it must
        // not shift the fields before it. This is the core invariant.
        String trickyBody = "line1\u0000line2\u0000\u0000done";
        KbPage original = page("Title", "", trickyBody, 1L, 2L, "bob", 0, List.of());

        KbPage decoded = roundTrip(original);

        assertEquals("Title", decoded.getTitle());
        assertEquals("bob", decoded.getLastModifiedBy());
        assertEquals(trickyBody, decoded.getMarkdownBody());
    }

    @Test
    public void bodyMayContainKbLinkMarkupAndNewlines() {
        String body = "See [[address:00401000|entry]]\n\n## Heading\n- bullet";
        KbPage original = page("T", "", body, 1L, 2L, "u", 0, List.of("a"));
        assertEquals(body, roundTrip(original).getMarkdownBody());
    }

    @Test
    public void controlCharsInTitleCannotDesyncDecoder() {
        // A hostile/corrupt title containing the separator byte must not be
        // able to inject extra fields -- sanitizeField strips it on encode.
        KbPage original = page("Ev\u0000ilTitle", "", "the real body",
                1L, 2L, "carol", 0, List.of("x"));

        KbPage decoded = roundTrip(original);

        assertFalse("NUL must not survive into a leading field",
                decoded.getTitle().indexOf('\u0000') >= 0);
        assertEquals("the real body", decoded.getMarkdownBody());
        assertEquals("carol", decoded.getLastModifiedBy());
        assertEquals(List.of("x"), decoded.getTags());
    }

    @Test
    public void nullFieldsDecodeToSafeDefaults() {
        KbPage original = new KbPage();
        original.setId("id-1");
        // title/parentId/body/modifiedBy all left null
        KbPage decoded = roundTrip(original);

        assertEquals("", decoded.getTitle());
        assertEquals("", decoded.getParentId());
        assertEquals("", decoded.getMarkdownBody());
        assertEquals("unknown", decoded.getLastModifiedBy());
        assertTrue(decoded.getTags().isEmpty());
    }

    @Test
    public void emptyAndBlankTagsAreDropped() {
        KbPage original = page("T", "", "b", 1L, 2L, "u", 0,
                Arrays.asList("keep", "", "  ", "also"));
        assertEquals(Arrays.asList("keep", "also"), roundTrip(original).getTags());
    }

    @Test
    public void legacyPreTagsFormatStillDecodes() {
        // Seven fields joined by NUL, no tags slot -- what an older plugin
        // version wrote. Must still recover the structured fields.
        String sep = String.valueOf(KbPageCodec.SEP);
        String legacy = String.join(sep,
                "Old Title", "parent-1", "5", "111", "222", "dave", "legacy body");

        KbPage decoded = new KbPage();
        KbPageCodec.decode(decoded, legacy);

        assertEquals("Old Title", decoded.getTitle());
        assertEquals("parent-1", decoded.getParentId());
        assertEquals(5, decoded.getSortOrder());
        assertEquals(111L, decoded.getCreatedAt());
        assertEquals(222L, decoded.getLastModifiedAt());
        assertEquals("dave", decoded.getLastModifiedBy());
        assertEquals("legacy body", decoded.getMarkdownBody());
        assertTrue(decoded.getTags().isEmpty());
    }

    @Test
    public void veryOldPlainStringDecodesAsBodyOnly() {
        // Data from before any field bundling: a bare string with no NULs.
        KbPage decoded = new KbPage();
        KbPageCodec.decode(decoded, "just some old note text");

        assertEquals("Untitled", decoded.getTitle());
        assertEquals("just some old note text", decoded.getMarkdownBody());
        assertEquals("unknown", decoded.getLastModifiedBy());
    }

    @Test
    public void garbledNumericFieldsFallBackToZero() {
        String sep = String.valueOf(KbPageCodec.SEP);
        String encoded = String.join(sep,
                "T", "", "notanint", "notalong", "x", "u", "", "body");
        KbPage decoded = new KbPage();
        KbPageCodec.decode(decoded, encoded);

        assertEquals(0, decoded.getSortOrder());
        assertEquals(0L, decoded.getCreatedAt());
        assertEquals(0L, decoded.getLastModifiedAt());
        assertEquals("body", decoded.getMarkdownBody());
    }

    @Test
    public void extractsKnownReferencesFromBody() {
        KbPage p = new KbPage();
        p.setMarkdownBody("intro [[address:00401000|entry]] and "
                + "[[function:main]] and [[bogus:xyz]] tail");
        KbPageCodec.extractReferences(p);

        List<KbReference> refs = p.getReferences();
        assertEquals("unknown ref types are ignored", 2, refs.size());
        assertEquals(KbReference.Type.ADDRESS, refs.get(0).getType());
        assertEquals("00401000", refs.get(0).getTarget());
        assertEquals("entry", refs.get(0).getLabel());
        assertEquals(KbReference.Type.FUNCTION, refs.get(1).getType());
        assertEquals("main", refs.get(1).getTarget());
    }

    @Test
    public void tagsWithSpacesRoundTripTrimmed() {
        KbPage original = page("T", "", "b", 1L, 2L, "u", 0,
                Arrays.asList("In-Progress", "high priority"));
        assertEquals(Arrays.asList("In-Progress", "high priority"),
                roundTrip(original).getTags());
    }
}
