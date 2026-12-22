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

import kb.model.KbPage;
import kb.model.KbReference;
import kb.ui.KbPageTransferHandler;
import kb.ui.KbTreeBuilder;
import kb.ui.PageQuery;
import kb.ui.SectionHeader;
import docking.widgets.textfield.HintTextField;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DropMode;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.JTree;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Owns the page tree, the search/filter bar, the tree widget itself, and the drag-and-drop feature.
 * 
 * Selection changes and drag-and-drop moves are reported through SelectionListener and
 * the supplied KbPageTransferHandler.Callback.
 */
public class TreeController {

    public interface SelectionListener {
        void onPageSelected(KbPage page);
    }

    /** Backs the tree's right-click context menu. */
    public interface ContextMenuListener {
        /** Creates a new note. parentId nests it under the right-clicked
         *  page, or is null to create a top-level note (right-click on the
         *  root or on empty space). */
        void onCreateNote(String parentId);

        void onRenameNote();

        void onSaveAsTemplate();

        void onDeleteNote();
    }

    private final SelectionListener selectionListener;
    private final ContextMenuListener contextMenuListener;

    private JPanel component;
    private JTree tree;
    private DefaultTreeModel treeModel;
    private KbTreeCellRenderer treeCellRenderer;
    private JTextField searchField;
    private SectionHeader header;
    private JComboBox<KbReference.Type> refTypeFilter;
    private JPopupMenu contextMenu;
    private JMenuItem renameMenuItem;
    private JMenuItem deleteMenuItem;
    private JMenuItem templateMenuItem;
    private String contextMenuParentId;

    private final KbTreeBuilder treeBuilder = new KbTreeBuilder();
    private List<KbPage> allPages = List.of();
    private KbPage selectedPage;

    public TreeController(SelectionListener selectionListener, KbPageTransferHandler.Callback dndCallback,
            ContextMenuListener contextMenuListener) {
        this.selectionListener = selectionListener;
        this.contextMenuListener = contextMenuListener;
        build(dndCallback);
    }

    public JComponent getComponent() {
        return component;
    }

    public KbPage getSelectedPage() {
        return selectedPage;
    }

    /** Re-applies the current filter and rebuilds the tree from this list. */
    public void setPages(List<KbPage> allPages) {
        this.allPages = allPages;
        applyFilter();
    }

    public void selectPage(String pageId) {
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) treeModel.getRoot();
        TreePath path = findPath(new TreePath(root), pageId);
        if (path != null) {
            tree.setSelectionPath(path);
            tree.scrollPathToVisible(path);
        }
    }

    /** Statuses, for the badges on page icons. */
    public void setWorkflow(kb.model.PageStatus.Workflow workflow) {
        treeCellRenderer.setWorkflow(workflow);
        tree.repaint();
    }

    /** Shows only the pages with this status. */
    public void filterByStatus(String slug) {
        searchField.setText(PageQuery.statusToken(slug));
        searchField.requestFocusInWindow();
    }

    /** Shows only the pages with this tag (by putting "tag:name" in the
     *  search box, where the user can see and clear it). */
    public void filterByTag(String tag) {
        searchField.setText(PageQuery.tagToken(tag));
        searchField.requestFocusInWindow();
    }

    /** Selects a page like {@link #selectPage}, first clearing the search /
     *  reference-type filter if that filter is what's hiding it -- for
     *  jumps to a page from elsewhere (a page link, the mentions panel). */
    public void revealPage(String pageId) {
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) treeModel.getRoot();
        boolean filterActive = !searchField.getText().trim().isEmpty()
                || refTypeFilter.getSelectedItem() != null;
        if (filterActive && findPath(new TreePath(root), pageId) == null) {
            searchField.setText("");
            refTypeFilter.setSelectedItem(null);
        }
        selectPage(pageId);
    }

    /** Clears the tracked selection without touching the tree's contents --
     *  used right before a delete + refresh so the refresh doesn't try to
     *  re-find the page that's about to be gone. */
    public void clearSelection() {
        selectedPage = null;
    }

    /** Resets to an empty tree with no filter -- used when no program is open. */
    public void clear() {
        allPages = List.of();
        selectedPage = null;
        searchField.setText("");
        refTypeFilter.setSelectedItem(null);
        treeModel.setRoot(new DefaultMutableTreeNode("Knowledge Base"));
    }

    // -------------------------
    // UI construction
    // -------------------------

    private void build(KbPageTransferHandler.Callback dndCallback) {
        searchField = new HintTextField("Search  (tag:name)");
        searchField.setToolTipText("<html>Filter pages by title, text or tag.<br>"
                + "<b>tag:name</b> shows only pages with that tag (click a tag to fill this in).</html>");
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                applyFilter();
            }
        });

        refTypeFilter = new JComboBox<>();
        refTypeFilter.addItem(null);
        for (KbReference.Type type : KbReference.Type.values()) {
            refTypeFilter.addItem(type);
        }
        refTypeFilter.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                    boolean isSelected, boolean cellHasFocus) {
                String text = value == null ? "All links" : refTypeLabel((KbReference.Type) value);
                return super.getListCellRendererComponent(list, text, index, isSelected, cellHasFocus);
            }
        });
        refTypeFilter.addActionListener(e -> applyFilter());

        JPanel filterPanel = new JPanel(new BorderLayout(4, 0));
        filterPanel.setBorder(BorderFactory.createEmptyBorder(0, 8, 6, 6));
        filterPanel.add(searchField, BorderLayout.CENTER);
        filterPanel.add(refTypeFilter, BorderLayout.EAST);

        treeModel = new DefaultTreeModel(new DefaultMutableTreeNode("Knowledge Base"));
        tree = new JTree(treeModel);
        // The root is just the tree's anchor; top-level pages read better
        // without it (right-click empty space to create one).
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        treeCellRenderer = new KbTreeCellRenderer();
        tree.setCellRenderer(treeCellRenderer);
        tree.setDragEnabled(true);
        tree.setDropMode(DropMode.ON_OR_INSERT);
        tree.setTransferHandler(new KbPageTransferHandler(tree, dndCallback));
        buildContextMenu();
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                maybeShowContextMenu(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                maybeShowContextMenu(e);
            }
        });
        tree.addTreeSelectionListener(e -> {
            Object node = tree.getLastSelectedPathComponent();
            if (node instanceof DefaultMutableTreeNode) {
                Object userObj = ((DefaultMutableTreeNode) node).getUserObject();
                if (userObj instanceof KbPage) {
                    selectedPage = (KbPage) userObj;
                    selectionListener.onPageSelected(selectedPage);
                }
            }
        });

        JScrollPane treeScroll = new JScrollPane(tree);
        treeScroll.setBorder(BorderFactory.createEmptyBorder());

        header = new SectionHeader("Pages");
        JPanel top = new JPanel(new BorderLayout());
        top.add(header, BorderLayout.NORTH);
        top.add(filterPanel, BorderLayout.CENTER);

        component = new JPanel(new BorderLayout());
        component.add(top, BorderLayout.NORTH);
        component.add(treeScroll, BorderLayout.CENTER);
    }

    // -------------------------
    // Search / filter
    // -------------------------

    /** Re-filters the tree from the in-memory page list using the current
     *  search text and reference-type filter -- does not touch the
     *  program, so it's safe (and fast) to call on every keystroke. */
    private void applyFilter() {
        PageQuery query = PageQuery.parse(searchField.getText());
        String keywordLower = query.text();
        KbReference.Type typeFilter = (KbReference.Type) refTypeFilter.getSelectedItem();
        boolean filterActive = !query.isEmpty() || typeFilter != null;

        List<KbPage> visible;
        if (!filterActive) {
            treeCellRenderer.setMatchedPageIds(null);
            visible = allPages;
        } else {
            Set<String> matchedIds = new HashSet<>();
            for (KbPage page : allPages) {
                if (query.matchesTags(page.getTags()) && matchesFilter(page, keywordLower, typeFilter)) {
                    matchedIds.add(page.getId());
                }
            }
            treeCellRenderer.setMatchedPageIds(matchedIds);
            visible = withAncestors(matchedIds);
        }

        DefaultMutableTreeNode root = treeBuilder.buildTree(visible);
        treeModel.setRoot(root);
        expandAll(new TreePath(root));
        if (filterActive) {
            int matched = 0;
            for (KbPage page : allPages) {
                if (query.matchesTags(page.getTags()) && matchesFilter(page, keywordLower, typeFilter)) {
                    matched++;
                }
            }
            header.setNote(matched + " of " + allPages.size());
        } else {
            header.setNote(allPages.isEmpty() ? "" : String.valueOf(allPages.size()));
        }
    }

    /** True if the page itself satisfies the keyword/reference-type
     *  filter. keywordLower empty and/or typeFilter null mean "no
     *  constraint on this dimension". Body text already contains the raw
     *  [[type:target|label]] markdown for every reference (see
     *  KbPageStore), so a body substring search also covers reference
     *  targets/labels without needing to scan page.getReferences() too.
     *  Tags aren't part of the body, so they're checked separately*/
    private boolean matchesFilter(KbPage page, String keywordLower, KbReference.Type typeFilter) {
        if (typeFilter != null && page.getReferences().stream().noneMatch(r -> r.getType() == typeFilter)) {
            return false;
        }
        if (keywordLower.isEmpty()) {
            return true;
        }
        String title = page.getTitle();
        String body = page.getMarkdownBody();
        if (title != null && title.toLowerCase().contains(keywordLower)) {
            return true;
        }
        if (body != null && body.toLowerCase().contains(keywordLower)) {
            return true;
        }
        return page.getTags().stream().anyMatch(tag -> tag.toLowerCase().contains(keywordLower));
    }

    /** Expands a set of matched page ids to also include every ancestor
     *  of each match, so the tree (built from whatever this returns) stays
     *  connected to the root instead of orphaning matched descendants
     *  whose non-matching parents got filtered out. */
    private List<KbPage> withAncestors(Set<String> matchedIds) {
        Map<String, KbPage> byId = KbPage.indexById(allPages);
        Set<String> visibleIds = new HashSet<>();
        for (String id : matchedIds) {
            int guard = 0;
            while (id != null && !id.isEmpty() && visibleIds.add(id) && guard++ < allPages.size() + 1) {
                KbPage p = byId.get(id);
                id = p == null ? null : p.getParentId();
            }
        }
        List<KbPage> visible = new ArrayList<>();
        for (KbPage page : allPages) {
            if (visibleIds.contains(page.getId())) {
                visible.add(page);
            }
        }
        return visible;
    }

    private static String refTypeLabel(KbReference.Type type) {
        if (type == KbReference.Type.DATATYPE) {
            return "Data Type";
        }
        String name = type.name();
        return name.charAt(0) + name.substring(1).toLowerCase();
    }

    // -------------------------
    // Right-click context menu
    // -------------------------

    private void buildContextMenu() {
        contextMenu = new JPopupMenu();

        JMenuItem createItem = new JMenuItem("Create New Note");
        createItem.addActionListener(e -> contextMenuListener.onCreateNote(contextMenuParentId));
        contextMenu.add(createItem);

        renameMenuItem = new JMenuItem("Rename Note");
        renameMenuItem.addActionListener(e -> contextMenuListener.onRenameNote());
        contextMenu.add(renameMenuItem);

        templateMenuItem = new JMenuItem("Save as Template\u2026");
        templateMenuItem.addActionListener(e -> contextMenuListener.onSaveAsTemplate());
        contextMenu.add(templateMenuItem);

        deleteMenuItem = new JMenuItem("Delete Note");
        deleteMenuItem.addActionListener(e -> contextMenuListener.onDeleteNote());
        contextMenu.add(deleteMenuItem);
    }

    /** Right-clicking a page selects it first (so the menu acts on what was
     *  actually clicked, not on whatever was selected before) and nests a
     *  "Create New Note" under it; right-clicking the root or empty space
     *  leaves the existing selection alone and creates a top-level note.
     *  Shown via an explicit show() rather than setComponentPopupMenu() so
     *  the enabled-state/parent-id updates below are guaranteed to land
     *  before the menu becomes visible. */
    private void maybeShowContextMenu(MouseEvent e) {
        if (!e.isPopupTrigger()) {
            return;
        }
        TreePath path = tree.getPathForLocation(e.getX(), e.getY());
        KbPage clickedPage = null;
        if (path != null) {
            tree.setSelectionPath(path);
            Object userObj = ((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject();
            if (userObj instanceof KbPage) {
                clickedPage = (KbPage) userObj;
            }
        }
        contextMenuParentId = clickedPage != null ? clickedPage.getId() : null;
        renameMenuItem.setEnabled(clickedPage != null);
        deleteMenuItem.setEnabled(clickedPage != null);
        templateMenuItem.setEnabled(clickedPage != null);
        contextMenu.show(e.getComponent(), e.getX(), e.getY());
    }

    // -------------------------
    // Tree helpers
    // -------------------------

    private TreePath findPath(TreePath path, String pageId) {
        DefaultMutableTreeNode node = (DefaultMutableTreeNode) path.getLastPathComponent();
        if (node.getUserObject() instanceof KbPage
                && ((KbPage) node.getUserObject()).getId().equals(pageId)) {
            return path;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            DefaultMutableTreeNode child = (DefaultMutableTreeNode) node.getChildAt(i);
            TreePath result = findPath(path.pathByAddingChild(child), pageId);
            if (result != null) {
                return result;
            }
        }
        return null;
    }

    private void expandAll(TreePath parent) {
        tree.expandPath(parent);
        DefaultMutableTreeNode node = (DefaultMutableTreeNode) parent.getLastPathComponent();
        for (int i = 0; i < node.getChildCount(); i++) {
            expandAll(parent.pathByAddingChild(node.getChildAt(i)));
        }
    }
}
