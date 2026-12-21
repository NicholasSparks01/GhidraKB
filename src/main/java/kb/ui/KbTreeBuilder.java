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

import kb.model.KbPage;

import javax.swing.tree.DefaultMutableTreeNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds a DefaultMutableTreeNode hierarchy from the flat list of
 * pages returned by KbPageStore.loadAll(), grouping children under
 * their parent and sorting by KbPage#getSortOrder() then title.
 *
 * Each tree node's user object is the KbPage itself (or the String
 * "Knowledge Base" for the synthetic root), so selection handling in the
 * provider can just cast and go.
 */
public class KbTreeBuilder {

    /**
     * Every page appears exactly once. A page whose parent isn't in the list
     * (its parent was deleted, or sync filed it under an id that never became
     * a page) or that sits in a parent cycle is shown at the top level
     * rather than dropped -- a stored page the tree can't reach would
     * otherwise be invisible, with no way to open, move or delete it.
     */
    public DefaultMutableTreeNode buildTree(List<KbPage> pages) {
        DefaultMutableTreeNode root = new DefaultMutableTreeNode("Knowledge Base");

        Map<String, DefaultMutableTreeNode> nodesById = new HashMap<>();
        Map<String, List<KbPage>> childrenByParent = new HashMap<>();

        for (KbPage page : pages) {
            nodesById.put(page.getId(), new DefaultMutableTreeNode(page));
            String parentKey = page.isRoot() ? "" : page.getParentId();
            childrenByParent.computeIfAbsent(parentKey, k -> new ArrayList<>()).add(page);
        }

        Set<String> attached = new HashSet<>();
        attachChildren(root, "", nodesById, childrenByParent, attached);

        List<KbPage> unreachable = new ArrayList<>();
        for (KbPage page : pages) {
            if (!attached.contains(page.getId())) {
                unreachable.add(page);
            }
        }
        unreachable.sort(ORDER);
        for (KbPage page : unreachable) {
            // Re-checked: attaching an earlier one may have pulled this one
            // in as its descendant.
            if (attached.add(page.getId())) {
                DefaultMutableTreeNode node = nodesById.get(page.getId());
                root.add(node);
                attachChildren(node, page.getId(), nodesById, childrenByParent, attached);
            }
        }
        return root;
    }

    private static final Comparator<KbPage> ORDER = Comparator.comparingInt(KbPage::getSortOrder)
            .thenComparing(p -> p.getTitle() == null ? "" : p.getTitle(), String.CASE_INSENSITIVE_ORDER);

    private void attachChildren(DefaultMutableTreeNode parentNode, String parentKey,
            Map<String, DefaultMutableTreeNode> nodesById,
            Map<String, List<KbPage>> childrenByParent, Set<String> attached) {

        List<KbPage> children = childrenByParent.get(parentKey);
        if (children == null) {
            return;
        }
        children.sort(ORDER);

        for (KbPage child : children) {
            // Each page attaches once, which also stops a parent cycle (or a
            // page listing itself as its own parent) from recursing forever.
            if (!attached.add(child.getId())) {
                continue;
            }
            DefaultMutableTreeNode childNode = nodesById.get(child.getId());
            parentNode.add(childNode);
            attachChildren(childNode, child.getId(), nodesById, childrenByParent, attached);
        }
    }
}
