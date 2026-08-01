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

import javax.swing.JComponent;
import javax.swing.JTree;
import javax.swing.TransferHandler;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreePath;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.IOException;

/**
 * Drag-and-drop support for reordering/reparenting KbPage nodes on the
 * nagivation tree. 
 * 
 * The draged page is carried as a same-JVM local object reference.
 * 
 * Actually committing a move (updating parentId/sortOrder or persisting through
 * KbPage Store) is left entirely to the supplied Callback.
 */

public class KbPageTransferHandler extends TransferHandler {

    /** Validates and performs page moves; a null targetParent means "the root". */
    public interface Callback {
        boolean canMove(KbPage dragged, KbPage targetParentOrNull);

        void movePage(KbPage dragged, KbPage targetParentOrNull, int dropIndex);
    }

    private static final DataFlavor PAGE_FLAVOR = new DataFlavor(KbPage.class, "KbPage");

    private final JTree tree;
    private final Callback callback;

    public KbPageTransferHandler(JTree tree, Callback callback) {
        this.tree = tree;
        this.callback = callback;
    }

    @Override
    public int getSourceActions(JComponent c) {
        return MOVE;
    }

    @Override
    protected Transferable createTransferable(JComponent c) {
        KbPage dragged = pageAt(tree.getSelectionPath());
        if (dragged == null) {
            return null;
        }
        return new Transferable() {
            @Override
            public DataFlavor[] getTransferDataFlavors() {
                return new DataFlavor[] {PAGE_FLAVOR};
            }

            @Override
            public boolean isDataFlavorSupported(DataFlavor flavor) {
                return PAGE_FLAVOR.equals(flavor);
            }

            @Override
            public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
                if (!isDataFlavorSupported(flavor)) {
                    throw new UnsupportedFlavorException(flavor);
                }
                return dragged;
            }
        };
    }

    @Override
    public boolean canImport(TransferSupport support) {
        if (!support.isDrop() || !support.isDataFlavorSupported(PAGE_FLAVOR)) {
            return false;
        }
        KbPage dragged = extractDragged(support);
        KbPage targetParent = targetParentFor(support);
        return dragged != null && callback.canMove(dragged, targetParent);
    }

    @Override
    public boolean importData(TransferSupport support) {
        if (!canImport(support)) {
            return false;
        }
        KbPage dragged = extractDragged(support);
        KbPage targetParent = targetParentFor(support);
        int dropIndex = ((JTree.DropLocation) support.getDropLocation()).getChildIndex();
        callback.movePage(dragged, targetParent, dropIndex);
        return true;
    }

    private KbPage targetParentFor(TransferSupport support) {
        JTree.DropLocation dl = (JTree.DropLocation) support.getDropLocation();
        return pageAt(dl.getPath());
    }

    private KbPage extractDragged(TransferSupport support) {
        try {
            Object data = support.getTransferable().getTransferData(PAGE_FLAVOR);
            return data instanceof KbPage ? (KbPage) data : null;
        } catch (UnsupportedFlavorException | IOException e) {
            return null;
        }
    }

    /** Returns the page at the given path's node, or null if the path is
     *  missing or points at the synthetic root (whose user object is a
     *  plain String, not a KbPage). */
    private KbPage pageAt(TreePath path) {
        if (path == null) {
            return null;
        }
        Object userObject = ((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject();
        return userObject instanceof KbPage ? (KbPage) userObject : null;
    }
}
