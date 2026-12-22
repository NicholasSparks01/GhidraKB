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
package kb.sync;

import ghidra.program.model.listing.Program;
import ghidra.util.Msg;
import kb.model.KbPage;
import kb.model.UserTemplates;
import kb.storage.CurrentUser;

import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Reconciles a Program's Knowledge Base against a folder of markdown files
 * (see kb.sync.SyncSettings for where the folder path/bookkeeping lives,
 * and the class-level plan this was built from for the full design).
 *
 * One page = one {@code .md} file; a page's children live in a sibling
 * folder matching its own filename (minus {@code .md}), Obsidian's common
 * "folder note" convention. A page's identity across renames/moves is its
 * {@code id} frontmatter field, not its path -- paths are recomputed from
 * current titles/parentage every pass.
 *
 * Change detection compares content hashes ({@link SyncHashes}) with the
 * ones recorded when the page and its file last agreed: a page changed if
 * its title, parent, tags or body did; a file changed if its text or its
 * place in the folder did. When both changed to the same thing, nothing
 * needs doing.
 *
 * Every public entry point here is best-effort and self-contained: I/O
 * failures are logged (Msg.error) rather than thrown, since reconcile()
 * runs automatically after nearly every action in the provider and a
 * popup on every single edit would be far more disruptive than a quiet
 * log entry for what's meant to be a background convenience feature.
 */
public class MarkdownSyncEngine {

    /** Implemented by the UI layer (KnowledgeBaseProvider) so this class
     *  stays Swing-free, mirroring KbPageTransferHandler.Callback /
     *  TagsPanel.Listener elsewhere in this plugin. */
    /** What to do when a page and its file both changed. */
    public enum Resolution {
        /** Write the page to the file. */
        KEEP_GHIDRA,
        /** Load the file into the page. */
        KEEP_FILE,
        /** Write the page to the file, and keep the file's version as a
         *  new page next to it. */
        KEEP_BOTH
    }

    /** Asked between reading and writing, with no transaction open (and
     *  possibly not on the Swing thread). */
    public interface ConflictResolver {
        /** Page changed both internally and externally since the last
         *  sync. */
        Resolution resolveConflict(KbPage internalPage, ExternalPage externalPage);

        /** This page's file existed at last sync and is gone now. Return
         *  true to delete the page, false to recreate its file. */
        boolean confirmDeleted(KbPage internalPage);
    }

    /** Key prefix for files that don't map to a page by id (no id, or a
     *  duplicate of another file's id) -- the NUL can't occur in an id. */
    private static final String UNMATCHED_KEY_PREFIX = "\0file:";

    private final PageRepository repo;
    private final SyncState settings;
    /** How a file is removed: the OS trash where there is one. */
    private final FileRemover remover;

    /** Removes a synced file whose page was deleted. */
    public interface FileRemover {
        void remove(Path file) throws IOException;
    }

    public MarkdownSyncEngine(Program program) {
        this(new ProgramPageRepository(program), new SyncSettings(program), MarkdownSyncEngine::trash);
    }

    public MarkdownSyncEngine(PageRepository repo, SyncState settings, FileRemover remover) {
        this.repo = repo;
        this.settings = settings;
        this.remover = remover;
    }

    /**
     * Counts markdown files under folderPath that don't correspond to any
     * page in currentPages -- i.e. how many notes would be imported as
     * brand-new pages if this folder were adopted right now. Used for the
     * one-time confirmation before enabling sync against a folder that may
     * already contain unrelated notes. Thrown IOExceptions are the
     * caller's to handle (this is a deliberate, user-initiated check, not
     * a background pass), unlike everything else in this class.
     */
    public int countUnrecognizedFiles(List<KbPage> currentPages, String folderPath) throws IOException {
        Path root = Paths.get(folderPath);
        if (!Files.isDirectory(root)) {
            return 0;
        }
        Set<String> knownIds = new HashSet<>();
        for (KbPage p : currentPages) {
            knownIds.add(p.getId());
        }
        int count = 0;
        for (Path file : findMarkdownFiles(root)) {
            MarkdownFrontmatter fm = MarkdownFrontmatter.parse(Files.readString(file));
            if (fm.id == null || !knownIds.contains(fm.id)) {
                count++;
            }
        }
        return count;
    }

    /** Runs one full reconcile pass, and says whether it changed any page
     *  or file. No-op if sync isn't configured for this program, or if the
     *  folder can't be read/created right now. */
    public boolean reconcile(ConflictResolver resolver) {
        if (!settings.isConfigured()) {
            return false;
        }
        try {
            return doReconcile(resolver);
        } catch (IOException e) {
            Msg.error(this, "Knowledge Base sync failed", e);
            return false;
        }
    }

    /** Removes (best-effort trash) the file for a page that's about to be
     *  deleted internally, and clears its sync markers -- called before
     *  the page itself is removed from KbPageStore, so the next reconcile
     *  pass doesn't mistake the now-orphaned file for a brand-new
     *  external page and resurrect what was just deleted. */
    public void notifyPageDeleted(KbPage page) {
        if (!settings.isConfigured()) {
            return;
        }
        try {
            Path root = Paths.get(settings.getFolderPath());
            if (Files.isDirectory(root)) {
                Path file = findFileById(root, page.getId());
                if (file != null) {
                    remover.remove(file);
                    Path childrenDir = childrenDirFor(file);
                    if (Files.isDirectory(childrenDir) && isEmptyDir(childrenDir)) {
                        Files.delete(childrenDir);
                    }
                }
            }
        } catch (IOException e) {
            Msg.error(this, "Could not remove the synced file for \"" + page.getTitle() + "\"", e);
        }

        int txId = settings.startTransaction();
        try {
            settings.clearPageMarkers(page.getId());
        } finally {
            settings.endTransaction(txId);
        }
    }

    // ----------------------------------------------------------------

    /** What a pass does with one page, decided before anything is
     *  written or anyone is asked. */
    private enum Action { NONE, PUSH, PULL, MARK, CONFLICT, MISSING }

    private record Step(KbPage page, ExternalPage ext, Action action, String planHash) {
    }

    private boolean doReconcile(ConflictResolver resolver) throws IOException {
        Path root = Paths.get(settings.getFolderPath());
        Files.createDirectories(root);

        // 1. Plan: read both sides and decide, writing nothing.
        List<KbPage> internalPages = repo.loadAll();
        Map<String, KbPage> internalById = new HashMap<>();
        for (KbPage p : internalPages) {
            internalById.put(p.getId(), p);
        }
        // Parents before children, so a renamed/reparented ancestor's
        // directory move (which carries its whole subtree with it) always
        // happens before any descendant tries to independently relocate
        // what's already been moved.
        internalPages.sort(Comparator.comparingInt(p -> depthOf(p, internalById)));
        Map<String, ExternalPage> externalById = discoverExternalPages(root, internalById);
        List<Step> steps = new ArrayList<>();
        for (KbPage page : internalPages) {
            ExternalPage ext = externalById.remove(page.getId());
            steps.add(new Step(page, ext, decide(page, ext), SyncHashes.page(page)));
        }
        // Anything left has no matching internal page: a brand-new note, or
        // a stale/unrecognized id.
        List<ExternalPage> fresh = new ArrayList<>(externalById.values());

        // 2. Ask, with no transaction open.
        Map<String, Resolution> resolutions = new HashMap<>();
        Map<String, Boolean> deletions = new HashMap<>();
        for (Step step : steps) {
            if (step.action() == Action.CONFLICT) {
                resolutions.put(step.page().getId(), resolver.resolveConflict(step.page(), step.ext()));
            } else if (step.action() == Action.MISSING) {
                deletions.put(step.page().getId(), resolver.confirmDeleted(step.page()));
            }
        }
        boolean nothingToDo = fresh.isEmpty()
                && steps.stream().allMatch(st -> st.action() == Action.NONE);
        if (nothingToDo) {
            return false;
        }

        // 3. Apply. A page edited since step 1 (while a question was up, or
        // by someone else) is left for the next pass.
        boolean changed = false;
        int progTx = repo.begin("Sync Knowledge Base with markdown folder");
        int settingsTx = settings.startTransaction();
        boolean success = false;
        try {
            Map<String, String> currentHashes = new HashMap<>();
            for (KbPage p : repo.loadAll()) {
                currentHashes.put(p.getId(), SyncHashes.page(p));
            }
            for (Step step : steps) {
                KbPage page = step.page();
                String id = page.getId();
                if (step.action() == Action.NONE || !step.planHash().equals(currentHashes.get(id))) {
                    continue;
                }
                ExternalPage ext = step.ext();
                switch (step.action()) {
                    case MARK -> settings.markSynced(id, step.planHash(), fileHashes.get(ext.getFile()),
                            ext.getMtime());
                    case PUSH -> {
                        pushPage(root, internalById, page, ext);
                        changed = true;
                    }
                    case PULL -> {
                        pullInto(repo, page, ext);
                        changed = true;
                    }
                    case MISSING -> {
                        if (deletions.get(id)) {
                            repo.delete(id);
                            settings.clearPageMarkers(id);
                        } else {
                            pushPage(root, internalById, page, null);
                        }
                        changed = true;
                    }
                    case CONFLICT -> {
                        Resolution r = resolutions.get(id);
                        if (r == Resolution.KEEP_FILE) {
                            pullInto(repo, page, ext);
                        } else {
                            pushPage(root, internalById, page, ext);
                            if (r == Resolution.KEEP_BOTH) {
                                keepFileAsNewPage(root, internalById, page, ext);
                            }
                        }
                        changed = true;
                    }
                    default -> {
                    }
                }
            }

            // New notes. Parents go first, so a new note inside a new note's
            // folder nests under the page just made for it (whose id only
            // exists from this point on).
            fresh.sort(Comparator.comparingInt((ExternalPage e) -> e.getFile().getNameCount())
                    .thenComparing(e -> e.getFile().toString()));
            Map<Path, String> owners = new HashMap<>(knownOwnerIdByFolder);
            for (ExternalPage ext : fresh) {
                String parentId = resolveParentId(ext.getFile().getParent(), root, owners);
                KbPage created = createFromExternal(repo, ext, parentId);
                changed = true;
                Path folder = childrenDirFor(ext.getFile()).normalize();
                if (Files.isDirectory(folder)) {
                    owners.put(folder, created.getId());
                }
            }

            success = true;
        } finally {
            settings.endTransaction(settingsTx);
            repo.end(progTx, success);
        }
        return changed;
    }

    /** What to do with a page, given its file (null if there's none). */
    private Action decide(KbPage page, ExternalPage ext) {
        String id = page.getId();
        String pageHash = settings.getPageHash(id);
        String fileHash = settings.getFileHash(id);
        long lastSyncedAt = settings.getLastSyncedAt(id);
        long lastPushMtime = settings.getLastPushMtime(id);
        boolean hashed = pageHash != null && fileHash != null;
        boolean everSynced = hashed || lastSyncedAt > 0 || lastPushMtime > 0;
        if (ext == null) {
            return everSynced ? Action.MISSING : Action.PUSH;
        }
        String fileNow = fileHashes.get(ext.getFile());
        boolean internalChanged;
        boolean externalChanged;
        if (hashed) {
            internalChanged = !SyncHashes.page(page).equals(pageHash);
            externalChanged = !fileNow.equals(fileHash);
        } else if (everSynced) {
            // Markers from before content hashes: one last time by
            // timestamp. Whatever happens, hashes are recorded after.
            internalChanged = page.getLastModifiedAt() > lastSyncedAt;
            externalChanged = ext.getMtime() > lastPushMtime;
        } else {
            // A file with this page's id that was never synced here (the
            // folder was just chosen, say).
            internalChanged = true;
            externalChanged = true;
        }
        if (externalChanged && sameContent(page, ext)) {
            // Both sides already agree (e.g. the file only moved along with
            // its parent's folder): just remember that.
            return Action.MARK;
        }
        if (internalChanged && externalChanged) {
            return Action.CONFLICT;
        }
        if (internalChanged) {
            return Action.PUSH;
        }
        if (externalChanged) {
            return Action.PULL;
        }
        return hashed ? Action.NONE : Action.MARK;
    }

    /** "Keep both": the file's version becomes a new page next to the
     *  original, "Title (file version)", with a file of its own. */
    private void keepFileAsNewPage(Path root, Map<String, KbPage> internalById, KbPage page, ExternalPage ext)
            throws IOException {
        KbPage copy = new KbPage(page.getTitle() + " (file version)", page.getParentId(), CurrentUser.get());
        copy.setMarkdownBody(ext.getBody());
        copy.setTags(ext.getTags());
        copy.setLastModifiedAt(parseIsoOr(ext.getModified(), System.currentTimeMillis()));
        copy.setLastModifiedBy(ext.getModifiedBy() != null ? ext.getModifiedBy() : CurrentUser.get());
        repo.save(copy);
        internalById.put(copy.getId(), copy);
        pushPage(root, internalById, copy, null);
    }

    private int depthOf(KbPage page, Map<String, KbPage> byId) {
        int depth = 0;
        String parentId = page.getParentId();
        int guard = 0;
        while (parentId != null && !parentId.isEmpty() && guard++ < byId.size() + 1) {
            KbPage parent = byId.get(parentId);
            if (parent == null) {
                break;
            }
            depth++;
            parentId = parent.getParentId();
        }
        return depth;
    }

    // ----------------------------------------------------------------
    // Discovery (file system -> ExternalPage)
    // ----------------------------------------------------------------

    private Map<String, ExternalPage> discoverExternalPages(Path root, Map<String, KbPage> internalById)
            throws IOException {
        List<Path> files = findMarkdownFiles(root);

        Map<Path, MarkdownFrontmatter> parsed = new HashMap<>();
        Map<Path, Long> mtimes = new HashMap<>();
        fileHashes = new HashMap<>();
        for (Path file : files) {
            String text = Files.readString(file);
            parsed.put(file, MarkdownFrontmatter.parse(text));
            mtimes.put(file, Files.getLastModifiedTime(file).toMillis());
            fileHashes.put(file, SyncHashes.file(relative(root, file), text));
        }

        Set<Path> duplicateCopies = findDuplicateCopies(root, files, parsed, mtimes, internalById);

        // A directory is "owned" by a page only if a sibling note (same
        // name, parent directory) maps to the id of a page that exists. A
        // copy's folder isn't owned by the original's id, or the copied
        // children would be filed under the original page. Nor is a folder
        // whose note carries an id this Program doesn't have (a note from
        // another Program's sync folder, say): that note is imported under
        // a new id, so filing children under the old one would make them
        // children of a page that never exists -- and invisible in the tree.
        // Folders of notes imported this pass are owned in doReconcile.
        Map<Path, String> ownerIdByFolder = new HashMap<>();
        knownOwnerIdByFolder = ownerIdByFolder;
        for (Map.Entry<Path, MarkdownFrontmatter> e : parsed.entrySet()) {
            String id = e.getValue().id;
            if (id == null || !internalById.containsKey(id) || duplicateCopies.contains(e.getKey())) {
                continue;
            }
            Path siblingFolder = childrenDirFor(e.getKey());
            if (Files.isDirectory(siblingFolder)) {
                ownerIdByFolder.put(siblingFolder.normalize(), id);
            }
        }

        Map<String, ExternalPage> result = new HashMap<>();
        for (Path file : files) {
            MarkdownFrontmatter fm = parsed.get(file);
            // A copy is treated as a brand-new note: no id, so the reconcile
            // pass imports it as a new page and stamps a fresh id into it.
            String id = duplicateCopies.contains(file) ? null : fm.id;
            String parentId = resolveParentId(file.getParent(), root, ownerIdByFolder);
            ExternalPage ext = new ExternalPage(id, stripMdExtension(file.getFileName().toString()),
                    parentId, fm.tags, fm.body, fm.created, fm.modified, fm.modifiedBy, file,
                    mtimes.get(file), fm.extraLines);
            // Files with no id, or an id that turns out not to match any
            // internal page, must stay distinguishable from each other --
            // key those by path instead of silently collapsing into one.
            result.put(id != null ? id : UNMATCHED_KEY_PREFIX + file, ext);
        }
        return result;
    }

    /**
     * Files whose id is also carried by another file (a note copied outside
     * Ghidra keeps the original's frontmatter). For each such id one file
     * keeps it -- see {@link DuplicateIds#choosePrimary} -- and the rest are
     * returned here, to be imported as new pages. Previously all but one
     * were silently dropped, and the survivor could be the copy.
     */
    /** Folders owned by existing pages, as found by the last
     *  {@link #discoverExternalPages} (see the comment there). */
    private Map<Path, String> knownOwnerIdByFolder = Map.of();
    /** Each file's {@link SyncHashes#file}, from the last discovery. */
    private Map<Path, String> fileHashes = Map.of();

    private Set<Path> findDuplicateCopies(Path root, List<Path> files, Map<Path, MarkdownFrontmatter> parsed,
            Map<Path, Long> mtimes, Map<String, KbPage> internalById) {
        Map<String, List<Path>> filesById = new HashMap<>();
        for (Path file : files) {
            String id = parsed.get(file).id;
            if (id != null) {
                filesById.computeIfAbsent(id, k -> new ArrayList<>()).add(file);
            }
        }
        Set<Path> copies = new HashSet<>();
        for (Map.Entry<String, List<Path>> e : filesById.entrySet()) {
            List<Path> group = e.getValue();
            if (group.size() < 2) {
                continue;
            }
            KbPage page = internalById.get(e.getKey());
            Path expected = page == null ? null
                    : resolveDirFor(root, page, internalById).resolve(sanitizeFilename(page.getTitle()) + ".md");
            Path primary = DuplicateIds.choosePrimary(group, mtimes, expected,
                    settings.getLastPushMtime(e.getKey()));
            for (Path f : group) {
                if (!f.equals(primary)) {
                    copies.add(f);
                }
            }
            Msg.info(this, "Knowledge Base sync: " + (group.size() - 1) + " other file(s) share the id of \""
                    + primary.getFileName() + "\"; importing them as new pages.");
        }
        return copies;
    }

    private String resolveParentId(Path dir, Path root, Map<Path, String> ownerIdByFolder) {
        Path normalized = dir.normalize();
        Path rootNormalized = root.normalize();
        while (normalized != null && !normalized.equals(rootNormalized)) {
            String ownerId = ownerIdByFolder.get(normalized);
            if (ownerId != null) {
                return ownerId;
            }
            normalized = normalized.getParent();
        }
        return "";
    }

    /** Skips hidden folders such as .trash and .obsidian -- see SyncPaths. */
    private List<Path> findMarkdownFiles(Path root) throws IOException {
        return SyncPaths.findMarkdownFiles(root);
    }

    private Path findFileById(Path root, String pageId) throws IOException {
        for (Path file : findMarkdownFiles(root)) {
            MarkdownFrontmatter fm = MarkdownFrontmatter.parse(Files.readString(file));
            if (pageId.equals(fm.id)) {
                return file;
            }
        }
        return null;
    }

    // ----------------------------------------------------------------
    // Push / pull / create
    // ----------------------------------------------------------------

    private void pushPage(Path root, Map<String, KbPage> internalById, KbPage page,
            ExternalPage existing) throws IOException {
        Path targetDir = resolveDirFor(root, page, internalById);
        Path targetFile = uniqueIfColliding(
                targetDir.resolve(sanitizeFilename(page.getTitle()) + ".md"),
                existing == null ? null : existing.getFile());

        Files.createDirectories(targetDir);
        if (existing != null && Files.exists(existing.getFile()) && !existing.getFile().equals(targetFile)) {
            if (!Files.exists(targetFile)) {
                Files.move(existing.getFile(), targetFile);
            }
            Path oldChildrenDir = childrenDirFor(existing.getFile());
            Path newChildrenDir = childrenDirFor(targetFile);
            if (Files.isDirectory(oldChildrenDir) && !Files.exists(newChildrenDir)) {
                Files.move(oldChildrenDir, newChildrenDir);
            }
        }

        MarkdownFrontmatter fm = new MarkdownFrontmatter();
        fm.id = page.getId();
        fm.tags = page.getTags();
        fm.created = toIso(page.getCreatedAt());
        fm.modified = toIso(page.getLastModifiedAt());
        fm.modifiedBy = page.getLastModifiedBy();
        fm.body = page.getMarkdownBody() == null ? "" : page.getMarkdownBody();
        // Keep the user's own frontmatter (Obsidian properties etc.) that this
        // plugin doesn't model -- rewriting the file must not drop it.
        if (existing != null) {
            fm.extraLines = new ArrayList<>(existing.getExtraFrontmatter());
        }

        String text = fm.render();
        Files.writeString(targetFile, text);
        long mtime = Files.getLastModifiedTime(targetFile).toMillis();
        settings.markSynced(page.getId(), SyncHashes.page(page), SyncHashes.file(relative(root, targetFile), text),
                mtime);
    }

    /** The title a page gets from its file: the file's name, unless that's
     *  just the page's own title made safe for a filename (or numbered to
     *  avoid a clash), in which case the page keeps its title. */
    static String titleFromFile(KbPage page, ExternalPage ext) {
        String name = ext.getTitle();
        String safe = sanitizeFilename(page.getTitle());
        if (name.equals(safe) || name.matches(java.util.regex.Pattern.quote(safe) + " \\(\\d+\\)")) {
            return page.getTitle();
        }
        return name;
    }

    /** Whether the file says the same as the page (title, parent, tags and
     *  body), so pulling it would change nothing. */
    private static boolean sameContent(KbPage page, ExternalPage ext) {
        return SyncHashes.page(page).equals(SyncHashes.content(titleFromFile(page, ext), ext.getParentId(),
                ext.getTags(), ext.getBody()));
    }

    private static String relative(Path root, Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }

    private void pullInto(PageRepository store, KbPage page, ExternalPage ext) {
        page.setTitle(titleFromFile(page, ext));
        page.setParentId(ext.getParentId());
        page.setMarkdownBody(ext.getBody());
        page.setTags(ext.getTags());
        long modifiedAt = parseIsoOr(ext.getModified(), System.currentTimeMillis());
        page.setLastModifiedAt(modifiedAt);
        page.setLastModifiedBy(ext.getModifiedBy() != null ? ext.getModifiedBy() : CurrentUser.get());

        store.save(page);
        settings.markSynced(page.getId(), SyncHashes.page(page), fileHashes.get(ext.getFile()), ext.getMtime());
    }

    private KbPage createFromExternal(PageRepository store, ExternalPage ext, String parentId) throws IOException {
        KbPage page = new KbPage(ext.getTitle(), parentId, CurrentUser.get());
        if (UserTemplates.FOLDER_ID.equals(ext.getId())) {
            // A folder shared with another program: its templates folder is
            // this one's too.
            page.setId(UserTemplates.FOLDER_ID);
        }
        page.setMarkdownBody(ext.getBody());
        page.setTags(ext.getTags());
        long modifiedAt = parseIsoOr(ext.getModified(), System.currentTimeMillis());
        page.setLastModifiedAt(modifiedAt);
        page.setLastModifiedBy(ext.getModifiedBy() != null ? ext.getModifiedBy() : CurrentUser.get());
        page.setCreatedAt(parseIsoOr(ext.getCreated(), modifiedAt));

        store.save(page);

        // Stamp the freshly-assigned id back into the file so the next
        // pass recognizes it instead of re-importing it as new again.
        MarkdownFrontmatter fm = new MarkdownFrontmatter();
        fm.id = page.getId();
        fm.tags = page.getTags();
        fm.created = toIso(page.getCreatedAt());
        fm.modified = toIso(page.getLastModifiedAt());
        fm.modifiedBy = page.getLastModifiedBy();
        fm.body = ext.getBody();
        fm.extraLines = new ArrayList<>(ext.getExtraFrontmatter());
        String text = fm.render();
        Files.writeString(ext.getFile(), text);

        long mtime = Files.getLastModifiedTime(ext.getFile()).toMillis();
        Path root = Paths.get(settings.getFolderPath());
        settings.markSynced(page.getId(), SyncHashes.page(page), SyncHashes.file(relative(root, ext.getFile()), text),
                mtime);
        return page;
    }

    // ----------------------------------------------------------------
    // Path helpers
    // ----------------------------------------------------------------

    /** Where a page's own .md file's siblings-of-children-folder is --
     *  e.g. ".../Networking.md" -> ".../Networking". Used both ways: to
     *  find an existing owned folder, and to compute where one should go. */
    private static Path childrenDirFor(Path mdFile) {
        return mdFile.resolveSibling(stripMdExtension(mdFile.getFileName().toString()));
    }

    /** Computes the directory a page's file belongs in, purely from
     *  current in-memory titles/parentage -- never from existing on-disk
     *  paths, so this is correct even mid-pass while ancestors are still
     *  being relocated. */
    private Path resolveDirFor(Path root, KbPage page, Map<String, KbPage> internalById) {
        List<String> segments = new ArrayList<>();
        String parentId = page.getParentId();
        int guard = 0;
        while (parentId != null && !parentId.isEmpty() && guard++ < internalById.size() + 1) {
            KbPage parent = internalById.get(parentId);
            if (parent == null) {
                break;
            }
            segments.add(sanitizeFilename(parent.getTitle()));
            parentId = parent.getParentId();
        }
        java.util.Collections.reverse(segments);
        Path dir = root;
        for (String segment : segments) {
            dir = dir.resolve(segment);
        }
        return dir;
    }

    private static Path uniqueIfColliding(Path candidate, Path ignoreIfThis) {
        if (!Files.exists(candidate) || candidate.equals(ignoreIfThis)) {
            return candidate;
        }
        String base = stripMdExtension(candidate.getFileName().toString());
        Path dir = candidate.getParent();
        int n = 2;
        Path attempt;
        do {
            attempt = dir.resolve(base + " (" + n + ").md");
            n++;
        } while (Files.exists(attempt) && !attempt.equals(ignoreIfThis));
        return attempt;
    }

    static String sanitizeFilename(String title) {
        String t = (title == null || title.isBlank()) ? "Untitled" : title.trim();
        return t.replaceAll("[/\\\\:*?\"<>|]", "-");
    }

    private static String stripMdExtension(String filename) {
        return filename.endsWith(".md") ? filename.substring(0, filename.length() - 3) : filename;
    }

    private static boolean isEmptyDir(Path dir) throws IOException {
        try (Stream<Path> entries = Files.list(dir)) {
            return entries.findAny().isEmpty();
        }
    }

    static void trash(Path file) throws IOException {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH)) {
            if (Desktop.getDesktop().moveToTrash(file.toFile())) {
                return;
            }
        }
        Files.deleteIfExists(file);
    }

    private static String toIso(long epochMillis) {
        return epochMillis <= 0 ? null : Instant.ofEpochMilli(epochMillis).toString();
    }

    private static long parseIsoOr(String iso, long fallback) {
        if (iso == null || iso.isBlank()) {
            return fallback;
        }
        try {
            return Instant.parse(iso).toEpochMilli();
        } catch (Exception e) {
            return fallback;
        }
    }
}
