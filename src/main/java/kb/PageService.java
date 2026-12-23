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
import kb.links.LinkRewriter;
import kb.model.KbPage;
import kb.model.KbReference;
import kb.model.PageLinks;
import kb.model.UserTemplates;
import kb.storage.KbPageStore;
import kb.storage.PageHistory;
import kb.storage.PageHistory.Version;
import kb.storage.Transactions;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Persistence and page-management business logic. 
 * It uses same convention per use making it easy to build off 
 * of for later features.
 */
public class PageService {

    private final Program program;

    public PageService(Program program) {
        this.program = program;
    }

    /** Runs a change as one undo step. */
    private void change(String description, Consumer<KbPageStore> work) {
        Transactions.run(program, description, () -> work.accept(new KbPageStore(program)));
    }

    public List<KbPage> loadAll() {
        return new KbPageStore(program).loadAll();
    }

    public KbPage createPage(String title, String parentId, String author) {
        return createPage(title, parentId, author, "");
    }

    /** Creates a page with a starting body. */
    public KbPage createPage(String title, String parentId, String author, String markdownBody) {
        return createPage(title, parentId, author, markdownBody, List.of());
    }

    /** Creates a page with a starting body and tags (from a template). */
    public KbPage createPage(String title, String parentId, String author, String markdownBody,
            List<String> tags) {
        KbPage page = new KbPage(title, parentId, author);
        page.setMarkdownBody(markdownBody);
        page.setTags(tags);
        addPage(page);
        return page;
    }

    /** Adds a page that's been filled in already. */
    public void addPage(KbPage page) {
        change("Create Knowledge Base page", store -> store.save(page));
    }

    /** Creates the templates folder if this program has none yet. */
    public void ensureTemplatesFolder() {
        if (loadAll().stream().noneMatch(p -> UserTemplates.FOLDER_ID.equals(p.getId()))) {
            change("Create Knowledge Base templates folder",
                    store -> store.save(UserTemplates.newFolder()));
        }
    }

    /** Stores a page's text and tags as a template, over {@code existing}
     *  (null: a new one), creating the templates folder if needed. */
    public void saveAsTemplate(KbPage source, String name, KbPage existing, String author) {
        boolean needsFolder = loadAll().stream().noneMatch(p -> UserTemplates.FOLDER_ID.equals(p.getId()));
        KbPage template = existing != null ? existing : new KbPage(name, UserTemplates.FOLDER_ID, author);
        template.setMarkdownBody(source.getMarkdownBody());
        template.setTags(source.getTags());
        template.touch(author);
        change("Save Knowledge Base template", store -> {
            if (needsFolder) {
                store.save(UserTemplates.newFolder());
            }
            store.save(template);
        });
    }

    /**
     * Renames a page and, in the same transaction (one undo step), rewrites
     * every {@code [[page:Old Title]]} link that pointed at it to the new
     * title. Links by page id need no change. Returns how many pages'
     * links were rewritten.
     */
    public int rename(KbPage page, String newTitle, String author, List<KbPage> allPages) {
        String oldTitle = page.getTitle();
        LinkRewriter.Retarget retarget = new LinkRewriter.Retarget(KbReference.Type.PAGE, t -> {
            KbPage linked = PageLinks.findByRef(allPages, t);
            return linked != null && linked.getId().equals(page.getId())
                    && t.trim().equalsIgnoreCase(oldTitle) ? newTitle : null;
        });
        List<KbPage> relinked = new ArrayList<>();
        List<String> newBodies = new ArrayList<>();
        for (KbPage p : allPages) {
            String body = p.getMarkdownBody();
            String rewritten = LinkRewriter.rewrite(body, List.of(retarget));
            if (rewritten != body) {
                relinked.add(p);
                newBodies.add(rewritten);
            }
        }
        change("Rename Knowledge Base page", store -> {
            for (int i = 0; i < relinked.size(); i++) {
                KbPage p = relinked.get(i);
                p.setMarkdownBody(newBodies.get(i));
                p.touch(author);
                if (p != page) {
                    store.save(p);
                }
            }
            page.setTitle(newTitle);
            page.touch(author);
            store.save(page);
        });
        return relinked.size();
    }

    /**
     * Applies link retargets (from renames in the Program) to every page
     * that has a matching link, in one transaction. Returns the number of
     * pages changed.
     */
    public int retargetLinks(List<LinkRewriter.Retarget> retargets, String author) {
        List<KbPage> changed = new ArrayList<>();
        List<String> newBodies = new ArrayList<>();
        for (KbPage p : loadAll()) {
            String body = p.getMarkdownBody();
            String rewritten = LinkRewriter.rewrite(body, retargets);
            if (rewritten != body) {
                changed.add(p);
                newBodies.add(rewritten);
            }
        }
        if (!changed.isEmpty()) {
            change("Update Knowledge Base links after rename", store -> {
                for (int i = 0; i < changed.size(); i++) {
                    KbPage p = changed.get(i);
                    p.setMarkdownBody(newBodies.get(i));
                    p.touch(author);
                    store.save(p);
                }
            });
        }
        return changed.size();
    }

    public void setTags(KbPage page, List<String> tags, String author) {
        setTags(page, tags, author, null);
    }

    /** @param session as in {@link #saveBody(KbPage, String, String, String)} */
    public void setTags(KbPage page, List<String> tags, String author, String session) {
        page.setTags(tags);
        page.touch(author);
        change("Edit Knowledge Base page tags", store -> store.save(page, session));
    }

    public void saveBody(KbPage page, String markdown, String author) {
        saveBody(page, markdown, author, null);
    }

    /** @param session the editing session, whose saves make one version in the
     *         page's history ({@link PageHistory#newSession}); or null */
    public void saveBody(KbPage page, String markdown, String author, String session) {
        page.setMarkdownBody(markdown);
        page.touch(author);
        change("Edit Knowledge Base page", store -> store.save(page, session));
    }

    /** How many pages a newer GhidraKB saved in a way this one can't read. */
    public int countNewer() {
        return new KbPageStore(program).countNewer();
    }

    // -- history

    /** A page's versions, newest first; the first is usually the page as it is
     *  now. */
    public List<Version> history(String pageId) {
        return new PageHistory(program).versions(pageId);
    }

    /** Gives a page back the text and tags it had. Its name and place stay as
     *  they are, and what it had until now is in its history. */
    public void restore(KbPage page, Version version, String author) {
        setTextAndTags(page, version.page().getMarkdownBody(), version.page().getTags(), author,
                "Restore Knowledge Base page");
    }

    /** Both in one step, and as a version of its own in the page's history. */
    public void setTextAndTags(KbPage page, String markdown, List<String> tags, String author, String what) {
        page.setMarkdownBody(markdown);
        page.setTags(List.copyOf(tags));
        page.touch(author);
        change(what, store -> store.save(page, PageHistory.newSession()));
    }

    /** Takes back what an editing session changed in the text, as if it had
     *  never been edited. What was typed stays in the page's history. */
    public void discardEdits(KbPage page, KbPage asItWas) {
        page.setMarkdownBody(asItWas.getMarkdownBody());
        page.setLastModifiedAt(asItWas.getLastModifiedAt());
        page.setLastModifiedBy(asItWas.getLastModifiedBy());
        change("Discard Knowledge Base edits", store -> store.save(page));
    }

    // Needed to ensure a page can be deleted. Must first move subpages
    public boolean hasChildren(List<KbPage> allPages, String pageId) {
        return allPages.stream().anyMatch(p -> pageId.equals(p.getParentId()));
    }

    public void delete(KbPage page) {
        change("Delete Knowledge Base page", store -> store.delete(page.getId()));
    }

    /** A page and every page under it, deepest first (children before
     *  their parent). Safe against parent cycles. */
    public static List<KbPage> subtree(KbPage root, List<KbPage> allPages) {
        List<KbPage> result = new ArrayList<>();
        collectSubtree(root, allPages, new HashSet<>(), result);
        return result;
    }

    private static void collectSubtree(KbPage page, List<KbPage> allPages, Set<String> seen,
            List<KbPage> out) {
        if (!seen.add(page.getId())) {
            return;
        }
        for (KbPage p : allPages) {
            if (page.getId().equals(p.getParentId())) {
                collectSubtree(p, allPages, seen, out);
            }
        }
        out.add(page);
    }

    /** Deletes these pages in one transaction (one undo step). */
    public void deleteAll(List<KbPage> pages) {
        String name = pages.size() == 1 ? "Delete Knowledge Base page" : "Delete Knowledge Base pages";
        change(name, store -> store.deleteAll(pages.stream().map(KbPage::getId).toList()));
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
        change("Move Knowledge Base page", store -> {
            for (int i = 0; i < destSiblings.size(); i++) {
                KbPage p = destSiblings.get(i);
                p.setSortOrder(i);
                store.save(p);
            }
        });
    }
}
