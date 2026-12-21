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
import kb.storage.CurrentUser;
import kb.storage.KbPageStore;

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
    public interface ConflictResolver {
        /** Page changed both internally and externally since the last
         *  sync. Return true to keep the Ghidra version (push), false to
         *  keep the file version (pull). */
        boolean resolveConflict(KbPage internalPage, ExternalPage externalPage);

        /** This page's file existed at last sync and is gone now. Return
         *  true to delete the page, false to recreate its file. */
        boolean confirmDeleted(KbPage internalPage);
    }

    private final Program program;
    private final SyncSettings settings;

    public MarkdownSyncEngine(Program program) {
        this.program = program;
        this.settings = new SyncSettings(program);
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

    /** Runs one full reconcile pass. No-op if sync isn't configured for
     *  this program, or if the folder can't be read/created right now. */
    public void reconcile(ConflictResolver resolver) {
        if (!settings.isConfigured()) {
            return;
        }
        try {
            doReconcile(resolver);
        } catch (IOException e) {
            Msg.error(this, "Knowledge Base sync failed", e);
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
                    trash(file);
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

    private void doReconcile(ConflictResolver resolver) throws IOException {
        Path root = Paths.get(settings.getFolderPath());
        Files.createDirectories(root);

        KbPageStore store = new KbPageStore(program);
        List<KbPage> internalPages = store.loadAll();
        Map<String, KbPage> internalById = new HashMap<>();
        for (KbPage p : internalPages) {
            internalById.put(p.getId(), p);
        }
        // Parents before children, so a renamed/reparented ancestor's
        // directory move (which carries its whole subtree with it) always
        // happens before any descendant tries to independently relocate
        // what's already been moved.
        internalPages.sort(Comparator.comparingInt(p -> depthOf(p, internalById)));

        Map<String, ExternalPage> externalById = discoverExternalPages(root);

        int progTx = program.startTransaction("Sync Knowledge Base with markdown folder");
        int settingsTx = settings.startTransaction();
        boolean success = false;
        try {
            for (KbPage page : internalPages) {
                ExternalPage ext = externalById.remove(page.getId());
                long lastSyncedAt = settings.getLastSyncedAt(page.getId());
                long lastPushMtime = settings.getLastPushMtime(page.getId());
                boolean everSynced = lastSyncedAt > 0 || lastPushMtime > 0;

                if (ext == null) {
                    if (everSynced) {
                        if (resolver.confirmDeleted(page)) {
                            store.delete(page.getId());
                            settings.clearPageMarkers(page.getId());
                        } else {
                            pushPage(root, internalById, page, null);
                        }
                    } else {
                        pushPage(root, internalById, page, null);
                    }
                    continue;
                }

                boolean internalChanged = page.getLastModifiedAt() > lastSyncedAt;
                boolean externalChanged = ext.getMtime() > lastPushMtime;

                if (internalChanged && externalChanged) {
                    if (resolver.resolveConflict(page, ext)) {
                        pushPage(root, internalById, page, ext);
                    } else {
                        pullInto(store, page, ext);
                    }
                } else if (internalChanged) {
                    pushPage(root, internalById, page, ext);
                } else if (externalChanged) {
                    pullInto(store, page, ext);
                }
            }

            // Anything left has no matching internal page: a brand-new
            // note, or a stale/unrecognized id.
            for (ExternalPage ext : externalById.values()) {
                createFromExternal(store, ext);
            }

            success = true;
        } finally {
            settings.endTransaction(settingsTx);
            program.endTransaction(progTx, success);
        }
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

    private Map<String, ExternalPage> discoverExternalPages(Path root) throws IOException {
        List<Path> files = findMarkdownFiles(root);

        Map<Path, MarkdownFrontmatter> parsed = new HashMap<>();
        Map<Path, Long> mtimes = new HashMap<>();
        for (Path file : files) {
            parsed.put(file, MarkdownFrontmatter.parse(Files.readString(file)));
            mtimes.put(file, Files.getLastModifiedTime(file).toMillis());
        }

        // A directory is "owned" by a page only if a sibling note (same
        // name, parent directory) maps to a known id.
        Map<Path, String> ownerIdByFolder = new HashMap<>();
        for (Map.Entry<Path, MarkdownFrontmatter> e : parsed.entrySet()) {
            String id = e.getValue().id;
            if (id == null) {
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
            String parentId = resolveParentId(file.getParent(), root, ownerIdByFolder);
            ExternalPage ext = new ExternalPage(fm.id, stripMdExtension(file.getFileName().toString()),
                    parentId, fm.tags, fm.body, fm.created, fm.modified, fm.modifiedBy, file,
                    mtimes.get(file), fm.extraLines);
            // Files with no id, or an id that turns out not to match any
            // internal page, must stay distinguishable from each other --
            // key those by path instead of silently collapsing into one.
            result.put(fm.id != null ? fm.id : " file:" + file, ext);
        }
        return result;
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

    private List<Path> findMarkdownFiles(Path root) throws IOException {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".md"))
                    .forEach(files::add);
        }
        return files;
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

        Files.writeString(targetFile, fm.render());
        long mtime = Files.getLastModifiedTime(targetFile).toMillis();
        settings.markSynced(page.getId(), page.getLastModifiedAt(), mtime);
    }

    private void pullInto(KbPageStore store, KbPage page, ExternalPage ext) {
        page.setTitle(ext.getTitle());
        page.setParentId(ext.getParentId());
        page.setMarkdownBody(ext.getBody());
        page.setTags(ext.getTags());
        long modifiedAt = parseIsoOr(ext.getModified(), System.currentTimeMillis());
        page.setLastModifiedAt(modifiedAt);
        page.setLastModifiedBy(ext.getModifiedBy() != null ? ext.getModifiedBy() : CurrentUser.get());

        store.save(page);
        settings.markSynced(page.getId(), page.getLastModifiedAt(), ext.getMtime());
    }

    private void createFromExternal(KbPageStore store, ExternalPage ext) throws IOException {
        KbPage page = new KbPage(ext.getTitle(), ext.getParentId(), CurrentUser.get());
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
        Files.writeString(ext.getFile(), fm.render());

        long mtime = Files.getLastModifiedTime(ext.getFile()).toMillis();
        settings.markSynced(page.getId(), page.getLastModifiedAt(), mtime);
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

    private static String sanitizeFilename(String title) {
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

    private static void trash(Path file) throws IOException {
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
