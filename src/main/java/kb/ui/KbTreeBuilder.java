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
import java.util.List;
import java.util.Map;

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

    public DefaultMutableTreeNode buildTree(List<KbPage> pages) {
        DefaultMutableTreeNode root = new DefaultMutableTreeNode("Knowledge Base");

        Map<String, DefaultMutableTreeNode> nodesById = new HashMap<>();
        Map<String, List<KbPage>> childrenByParent = new HashMap<>();

        for (KbPage page : pages) {
            nodesById.put(page.getId(), new DefaultMutableTreeNode(page));
            String parentKey = page.isRoot() ? "" : page.getParentId();
            childrenByParent.computeIfAbsent(parentKey, k -> new ArrayList<>()).add(page);
        }

        attachChildren(root, "", nodesById, childrenByParent);
        return root;
    }

    private void attachChildren(DefaultMutableTreeNode parentNode, String parentKey,
            Map<String, DefaultMutableTreeNode> nodesById,
            Map<String, List<KbPage>> childrenByParent) {

        List<KbPage> children = childrenByParent.get(parentKey);
        if (children == null) {
            return;
        }
        children.sort(Comparator.comparingInt(KbPage::getSortOrder)
                .thenComparing(KbPage::getTitle, String.CASE_INSENSITIVE_ORDER));

        for (KbPage child : children) {
            DefaultMutableTreeNode childNode = nodesById.get(child.getId());
            parentNode.add(childNode);
            // Recurse using the child's own id as the next parent key,
            // guarding against a page accidentally listing itself as its
            // own parent (would infinite-loop otherwise).
            if (!child.getId().equals(parentKey)) {
                attachChildren(childNode, child.getId(), nodesById, childrenByParent);
            }
        }
    }
}
