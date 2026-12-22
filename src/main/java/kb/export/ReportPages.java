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
package kb.export;

import kb.model.KbPage;
import kb.model.PageStatus;
import kb.ui.KbTreeBuilder;

import javax.swing.tree.DefaultMutableTreeNode;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

/**
 * Which pages go into an exported report, in tree order: a page and its
 * sub-pages or everything, narrowed down by tag and status.
 */
public final class ReportPages {

    /** Matches pages without any status. */
    public static final String NO_STATUS = "";

    /**
     * What to export.
     *
     * @param rootId only this page and those under it; null for all pages
     * @param tag only pages with this tag; null for any
     * @param status only pages with this status (its slug), or
     *        {@link #NO_STATUS}; null for any
     */
    public record Selection(String rootId, String tag, String status) {

        boolean matches(KbPage page) {
            if (tag != null && page.getTags().stream().noneMatch(t -> t.trim().equalsIgnoreCase(tag.trim()))) {
                return false;
            }
            if (status == null) {
                return true;
            }
            String has = PageStatus.of(page.getTags());
            return status.isEmpty() ? has == null : status.equals(has);
        }
    }

    /**
     * A page in the report.
     *
     * @param depth 0 for the topmost
     * @param included false if it doesn't match, and is only there as the
     *        heading over a page that does
     */
    public record Entry(KbPage page, int depth, boolean included) {
    }

    private ReportPages() {
    }

    public static List<Entry> select(List<KbPage> pages, Selection selection) {
        DefaultMutableTreeNode top = new KbTreeBuilder().buildTree(pages);
        List<Entry> result = new ArrayList<>();
        if (selection.rootId() == null) {
            addChildren(top, 0, selection, result);
            return result;
        }
        for (Enumeration<?> e = top.depthFirstEnumeration(); e.hasMoreElements();) {
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) e.nextElement();
            if (node.getUserObject() instanceof KbPage p && selection.rootId().equals(p.getId())) {
                add(node, 0, selection, result);
                break;
            }
        }
        return result;
    }

    /** How many pages match, leaving out those that are only headings. */
    public static int count(List<Entry> entries) {
        return (int) entries.stream().filter(Entry::included).count();
    }

    private static void addChildren(DefaultMutableTreeNode node, int depth, Selection selection, List<Entry> result) {
        for (int i = 0; i < node.getChildCount(); i++) {
            add((DefaultMutableTreeNode) node.getChildAt(i), depth, selection, result);
        }
    }

    private static void add(DefaultMutableTreeNode node, int depth, Selection selection, List<Entry> result) {
        KbPage page = (KbPage) node.getUserObject();
        int at = result.size();
        boolean included = selection.matches(page);
        result.add(new Entry(page, depth, included));
        addChildren(node, depth + 1, selection, result);
        if (!included && result.size() == at + 1) {
            result.remove(at); // nothing under it matches either
        }
    }
}
