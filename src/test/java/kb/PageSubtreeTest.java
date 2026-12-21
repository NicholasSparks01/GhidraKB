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

import kb.model.KbPage;
import org.junit.Test;

import java.util.List;

/** Which pages a recursive delete takes, and in what order. */
public class PageSubtreeTest {

    private static KbPage page(String title, KbPage parent) {
        return new KbPage(title, parent == null ? null : parent.getId(), "me");
    }

    private static List<String> titles(List<KbPage> pages) {
        return pages.stream().map(KbPage::getTitle).toList();
    }

    @Test
    public void leafIsJustItself() {
        KbPage a = page("a", null);
        assertEquals(List.of("a"), titles(PageService.subtree(a, List.of(a, page("b", null)))));
    }

    @Test
    public void childrenComeBeforeTheirParent() {
        KbPage root = page("root", null);
        KbPage child = page("child", root);
        KbPage grandchild = page("grandchild", child);
        KbPage other = page("other", null);
        List<KbPage> all = List.of(grandchild, other, root, child);
        assertEquals(List.of("grandchild", "child", "root"), titles(PageService.subtree(root, all)));
        assertEquals(List.of("grandchild", "child"), titles(PageService.subtree(child, all)));
    }

    @Test
    public void parentCycleEndsInsteadOfLooping() {
        KbPage a = page("a", null);
        KbPage b = page("b", a);
        a.setParentId(b.getId());
        assertEquals(List.of("b", "a"), titles(PageService.subtree(a, List.of(a, b))));
    }
}
