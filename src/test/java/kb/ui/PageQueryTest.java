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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

/** Parsing the page tree's search box. */
public class PageQueryTest {

    @Test
    public void plainTextIsLowercasedTextOnly() {
        PageQuery q = PageQuery.parse("  Parse   Header ");
        assertEquals(List.of(), q.tags());
        assertEquals("parse header", q.text());
    }

    @Test
    public void tagTermsAreSplitOut() {
        PageQuery q = PageQuery.parse("tag:crypto key TAG:Boot");
        assertEquals(List.of("crypto", "boot"), q.tags());
        assertEquals("key", q.text());
    }

    @Test
    public void quotedTagsMayHaveSpaces() {
        PageQuery q = PageQuery.parse("tag:\"to do\" urgent");
        assertEquals(List.of("to do"), q.tags());
        assertEquals("urgent", q.text());
    }

    @Test
    public void pageNeedsEveryTagIgnoringCase() {
        PageQuery q = PageQuery.parse("tag:crypto tag:boot");
        assertTrue(q.matchesTags(List.of("Boot", "crypto", "triage")));
        assertFalse(q.matchesTags(List.of("crypto")));
    }

    @Test
    public void tagTokenRoundTrips() {
        assertEquals("tag:crypto", PageQuery.tagToken("crypto"));
        assertEquals("tag:\"to do\"", PageQuery.tagToken("to do"));
        assertEquals(List.of("to do"), PageQuery.parse(PageQuery.tagToken("to do")).tags());
    }

    @Test
    public void statusTermsMatchStatusTags() {
        PageQuery q = PageQuery.parse("status:In-Progress crc");
        assertEquals(List.of("status/in-progress"), q.tags());
        assertEquals("crc", q.text());
        assertTrue(q.matchesTags(List.of("crypto", "status/in-progress")));
        assertFalse(q.matchesTags(List.of("status/done")));
        assertEquals(List.of("status/needs-review"), PageQuery.parse("status:\"Needs review\"").tags());
    }

    @Test
    public void emptyQuery() {
        assertTrue(PageQuery.parse("   ").isEmpty());
        assertFalse(PageQuery.parse("tag:x").isEmpty());
    }
}
