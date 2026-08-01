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

import ghidra.program.model.listing.Program;
import kb.model.KbPage;
import kb.storage.KbPageStore;
import kb.storage.Transactions;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Persistence and page-management business logic. 
 * It uses same convention per use making it easy to build off 
 * of for later features.
 */
public class PageService {

    private final Program program;
    private final KbPageStore store;

    public PageService(Program program) {
        this.program = program;
        this.store = new KbPageStore(program);
    }

    public List<KbPage> loadAll() {
        return store.loadAll();
    }

    public KbPage createPage(String title, String parentId, String author) {
        KbPage page = new KbPage(title, parentId, author);
        Transactions.run(program, "Create Knowledge Base page", () -> store.save(page));
        return page;
    }

    public void rename(KbPage page, String newTitle, String author) {
        page.setTitle(newTitle);
        page.touch(author);
        Transactions.run(program, "Rename Knowledge Base page", () -> store.save(page));
    }

    public void setTags(KbPage page, List<String> tags, String author) {
        page.setTags(tags);
        page.touch(author);
        Transactions.run(program, "Edit Knowledge Base page tags", () -> store.save(page));
    }

    public void saveBody(KbPage page, String markdown, String author) {
        page.setMarkdownBody(markdown);
        page.touch(author);
        Transactions.run(program, "Edit Knowledge Base page", () -> store.save(page));
    }

    // Needed to ensure a page can be deleted. Must first move subpages
    public boolean hasChildren(List<KbPage> allPages, String pageId) {
        return allPages.stream().anyMatch(p -> pageId.equals(p.getParentId()));
    }

    public void delete(KbPage page) {
        Transactions.run(program, "Delete Knowledge Base page", () -> store.delete(page.getId()));
    }

    // Would parenting dragged under targetParentOrNull create a cycle?
    public boolean canMove(KbPage dragged, KbPage targetParentOrNull, List<KbPage> allPages) {
        if (dragged == null) {
            return false;
        }
        String targetParentId = targetParentOrNull == null ? "" : targetParentOrNull.getId();
        return !isSelfOrDescendant(targetParentId, dragged.getId(), allPages);
    }

    private boolean isSelfOrDescendant(String candidateId, String draggedId, List<KbPage> allPages) {
        if (candidateId == null || candidateId.isEmpty()) {
            return false;
        }
        Map<String, KbPage> byId = KbPage.indexById(allPages);
        String current = candidateId;
        int guard = 0;
        while (current != null && !current.isEmpty() && guard++ < allPages.size() + 1) {
            if (current.equals(draggedId)) {
                return true;
            }
            KbPage p = byId.get(current);
            current = p == null ? null : p.getParentId();
        }
        return false;
    }

    /** Reparents (if needed) and repositions a page among its new
     *  siblings, renumbering their sortOrder so the tree's display order
     *  (sortOrder then title -- see KbTreeBuilder) matches where it was
     *  dropped. Only the moved page's old parent is left untouched: its
     *  remaining children keep their existing sortOrder values, which
     *  still sort correctly relative to each other once the moved page's
     *  slot is gone. */
    public void move(KbPage dragged, KbPage targetParentOrNull, int dropIndex, List<KbPage> allPages) {
        String newParentId = targetParentOrNull == null ? "" : targetParentOrNull.getId();

        List<KbPage> destSiblings = new ArrayList<>();
        for (KbPage p : allPages) {
            String parentId = p.getParentId() == null ? "" : p.getParentId();
            if (parentId.equals(newParentId)) {
                destSiblings.add(p);
            }
        }
        destSiblings.sort(Comparator.comparingInt(KbPage::getSortOrder)
                .thenComparing(KbPage::getTitle, String.CASE_INSENSITIVE_ORDER));

        int draggedOldIndex = destSiblings.indexOf(dragged);
        if (draggedOldIndex >= 0) {
            destSiblings.remove(draggedOldIndex);
        }

        int insertIndex = dropIndex < 0 ? destSiblings.size() : dropIndex;
        if (draggedOldIndex >= 0 && draggedOldIndex < insertIndex) {
            insertIndex--;
        }
        insertIndex = Math.max(0, Math.min(insertIndex, destSiblings.size()));
        destSiblings.add(insertIndex, dragged);

        dragged.setParentId(newParentId);
        Transactions.run(program, "Move Knowledge Base page", () -> {
            for (int i = 0; i < destSiblings.size(); i++) {
                KbPage p = destSiblings.get(i);
                p.setSortOrder(i);
                store.save(p);
            }
        });
    }
}
