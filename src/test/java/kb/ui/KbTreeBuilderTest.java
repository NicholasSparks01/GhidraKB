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

import kb.model.KbPage;
import org.junit.Test;

import javax.swing.tree.DefaultMutableTreeNode;
import java.util.ArrayList;
import java.util.List;

/**
 * The page tree must show every stored page: a page the tree can't reach
 * from the root has no way to be opened, moved or deleted.
 */
public class KbTreeBuilderTest {

    private static KbPage page(String title, String parentId) {
        return new KbPage(title, parentId, "tester");
    }

    /** Titles in depth-first order, indented two spaces per level. */
    private static List<String> outline(DefaultMutableTreeNode root) {
        List<String> lines = new ArrayList<>();
        walk(root, 0, lines);
        return lines;
    }

    private static void walk(DefaultMutableTreeNode node, int depth, List<String> lines) {
        for (int i = 0; i < node.getChildCount(); i++) {
            DefaultMutableTreeNode child = (DefaultMutableTreeNode) node.getChildAt(i);
            lines.add("  ".repeat(depth) + ((KbPage) child.getUserObject()).getTitle());
            walk(child, depth + 1, lines);
        }
    }

    @Test
    public void nestsChildrenUnderParentsSortedByTitle() {
        KbPage b = page("beta", null);
        KbPage a = page("Alpha", "");
        KbPage child = page("Child", a.getId());

        assertEquals(List.of("Alpha", "  Child", "beta"),
                outline(new KbTreeBuilder().buildTree(List.of(b, child, a))));
    }

    @Test
    public void pageWithMissingParentIsShownAtTopLevelWithItsChildren() {
        KbPage orphan = page("Orphan", "id-of-a-deleted-page");
        KbPage orphanChild = page("Orphan child", orphan.getId());
        KbPage normal = page("Normal", null);

        assertEquals(List.of("Normal", "Orphan", "  Orphan child"),
                outline(new KbTreeBuilder().buildTree(List.of(orphanChild, normal, orphan))));
    }

    @Test
    public void parentCycleIsShownOnceInsteadOfDropped() {
        KbPage a = page("A", null);
        KbPage b = page("B", a.getId());
        a.setParentId(b.getId());
        KbPage self = page("Self", null);
        self.setParentId(self.getId());

        List<String> lines = outline(new KbTreeBuilder().buildTree(List.of(a, b, self)));

        assertEquals(List.of("A", "  B", "Self"), lines);
    }
}
