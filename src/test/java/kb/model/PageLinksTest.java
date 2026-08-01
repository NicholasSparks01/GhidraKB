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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import kb.storage.KbPageCodec;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

/**
 * Tests for {@code [[page:...]]} resolution and the reverse backlinks view.
 */
public class PageLinksTest {

    private static KbPage page(String id, String title, String body) {
        KbPage p = new KbPage();
        p.setId(id);
        p.setTitle(title);
        p.setMarkdownBody(body);
        // References are derived from the body exactly as they are at load time.
        KbPageCodec.extractReferences(p);
        return p;
    }

    @Test
    public void findByRefMatchesExactId() {
        KbPage a = page("id-a", "Alpha", "");
        KbPage b = page("id-b", "Beta", "");
        assertSame(b, PageLinks.findByRef(Arrays.asList(a, b), "id-b"));
    }

    @Test
    public void findByRefMatchesTitleCaseInsensitively() {
        KbPage a = page("id-a", "Alpha", "");
        assertSame(a, PageLinks.findByRef(List.of(a), "alpha"));
        assertSame(a, PageLinks.findByRef(List.of(a), "  ALPHA  "));
    }

    @Test
    public void findByRefPrefersIdOverTitle() {
        // A page whose title happens to equal another page's id must not
        // shadow the real id match.
        KbPage a = page("shared", "Alpha", "");
        KbPage b = page("id-b", "shared", "");
        assertSame(a, PageLinks.findByRef(Arrays.asList(a, b), "shared"));
    }

    @Test
    public void findByRefReturnsNullForNoMatchOrEmpty() {
        KbPage a = page("id-a", "Alpha", "");
        assertNull(PageLinks.findByRef(List.of(a), "nope"));
        assertNull(PageLinks.findByRef(List.of(a), ""));
        assertNull(PageLinks.findByRef(List.of(a), null));
    }

    @Test
    public void backlinksFindsLinkingPagesByTitleAndId() {
        KbPage target = page("id-t", "Target", "");
        KbPage byTitle = page("id-1", "One", "see [[page:Target]]");
        KbPage byId = page("id-2", "Two", "see [[page:id-t|the target]]");
        KbPage unrelated = page("id-3", "Three", "no links here");

        List<KbPage> all = Arrays.asList(target, byTitle, byId, unrelated);
        List<KbPage> backlinks = PageLinks.backlinksTo(target, all);

        assertEquals(Arrays.asList(byTitle, byId), backlinks);
    }

    @Test
    public void backlinksExcludesSelfLinks() {
        KbPage selfRef = page("id-t", "Target", "I mention [[page:Target]] myself");
        List<KbPage> backlinks = PageLinks.backlinksTo(selfRef, List.of(selfRef));
        assertTrue(backlinks.isEmpty());
    }

    @Test
    public void backlinksDeduplicatesMultipleLinksFromSamePage() {
        KbPage target = page("id-t", "Target", "");
        KbPage twice = page("id-1", "One", "[[page:Target]] and again [[page:id-t]]");

        List<KbPage> backlinks = PageLinks.backlinksTo(target, Arrays.asList(target, twice));
        assertEquals(1, backlinks.size());
        assertSame(twice, backlinks.get(0));
    }

    @Test
    public void backlinksIgnoresNonPageReferences() {
        KbPage target = page("id-t", "Target", "");
        KbPage addrOnly = page("id-1", "One", "jump [[address:00401000]] not a page");

        assertTrue(PageLinks.backlinksTo(target, Arrays.asList(target, addrOnly)).isEmpty());
    }

    @Test
    public void backlinksIgnoresBrokenLinks() {
        KbPage target = page("id-t", "Target", "");
        KbPage broken = page("id-1", "One", "[[page:DoesNotExist]]");

        assertTrue(PageLinks.backlinksTo(target, Arrays.asList(target, broken)).isEmpty());
    }
}
