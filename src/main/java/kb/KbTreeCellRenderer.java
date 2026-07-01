package kb;

import kb.model.KbPage;
import resources.Icons;

import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import java.awt.Color;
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

    @Override
    public Component getTreeCellRendererComponent(JTree tree, Object value,
            boolean selected, boolean expanded, boolean leaf, int row, boolean hasFocus) {

        super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, hasFocus);

        if (value instanceof DefaultMutableTreeNode) {
            Object userObj = ((DefaultMutableTreeNode) value).getUserObject();
            if (userObj instanceof KbPage) {
                KbPage page = (KbPage) userObj;
                setText(page.getTitle());
                setIcon(Icons.INFO_ICON);
                setToolTipText("Last edited by " + page.getLastModifiedBy());
                if (!selected && matchedPageIds != null && !matchedPageIds.contains(page.getId())) {
                    setForeground(Color.GRAY);
                }
                return this;
            }
            if ("Knowledge Base".equals(userObj)) {
                setText("Knowledge Base");
                setIcon(Icons.OPEN_FOLDER_ICON);
                setToolTipText(null);
                return this;
            }
        }
        setToolTipText(null);
        return this;
    }
}
