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

import kb.model.PageStatus;
import javax.swing.Icon;
import java.util.List;
import kb.model.KbPage;
import kb.ui.KbIcons;
import kb.ui.KbTheme;

import javax.swing.BorderFactory;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import java.awt.Component;
import java.util.Set;

/**
 * Renders tree nodes so the root reads as "Knowledge Base" and every page
 * node shows its title with a simple page icon. Keeping this separate from
 * KbTreeBuilder means the data structure (DefaultMutableTreeNode wrapping
 * a KbPage) stays independent of how it's drawn.
 */
public class KbTreeCellRenderer extends DefaultTreeCellRenderer {

    // Null means "no search/filter active" -- every page renders normally.
    // When set, pages whose id isn't in this set are only being shown as
    // ancestor context for a matching descendant, so they're dimmed to
    // visually separate actual matches from the breadcrumb trail down to them.
    private Set<String> matchedPageIds;

    public void setMatchedPageIds(Set<String> matchedPageIds) {
        this.matchedPageIds = matchedPageIds;
    }

    private PageStatus.Workflow workflow = PageStatus.Workflow.parse(null);

    void setWorkflow(PageStatus.Workflow workflow) {
        this.workflow = workflow;
    }

    @Override
    public Component getTreeCellRendererComponent(JTree tree, Object value,
            boolean selected, boolean expanded, boolean leaf, int row, boolean hasFocus) {

        super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, hasFocus);
        setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 6));
        setIconTextGap(6);

        if (value instanceof DefaultMutableTreeNode node && node.getUserObject() instanceof KbPage page) {
            setText(page.getTitle());
            Icon icon = node.getChildCount() > 0 ? KbIcons.PAGE_STACK : KbIcons.PAGE;
            PageStatus.Status status = workflow.find(PageStatus.of(page.getTags()));
            setIcon(status == null ? icon : KbIcons.withDot(icon, KbTheme.statusColor(status)));
            StringBuilder tip = new StringBuilder("<html><b>").append(escape(page.getTitle())).append("</b>");
            if (page.getLastModifiedBy() != null) {
                tip.append("<br>Edited by ").append(escape(page.getLastModifiedBy()));
            }
            if (status != null) {
                tip.append("<br>Status: ").append(escape(status.name()));
            }
            List<String> tags = PageStatus.withoutStatus(page.getTags());
            if (!tags.isEmpty()) {
                tip.append("<br>Tags: ").append(escape(String.join(", ", tags)));
            }
            setToolTipText(tip.append("</html>").toString());
            if (!selected && matchedPageIds != null && !matchedPageIds.contains(page.getId())) {
                setForeground(KbTheme.muted());
            }
            return this;
        }
        setText(String.valueOf(value instanceof DefaultMutableTreeNode n ? n.getUserObject() : value));
        setIcon(null);
        setToolTipText(null);
        return this;
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
