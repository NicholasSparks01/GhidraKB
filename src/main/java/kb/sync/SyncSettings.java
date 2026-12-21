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

import ghidra.framework.options.Options;
import ghidra.program.model.listing.Program;
import ghidra.program.model.listing.ProgramUserData;

/**
 * Per-user, local-machine settings for syncing a Program's Knowledge Base
 * to a folder of markdown files.
 *
 * Deliberately backed by {@link Program#getProgramUserData()} rather than
 * the regular (shared) Program Options that {@code KbPageStore} uses --
 * "where on my disk is my Obsidian vault" and "what have I personally
 * already synced" are inherently per-user concerns, unlike the KB content
 * itself. ProgramUserData exposes the same {@link Options}-shaped API as
 * regular Options, just routed to storage that never travels through
 * checkin/checkout/merge. Two teammates can point the same shared Program
 * at two different local vaults without this touching the collaborative
 * KB data at all -- which also means none of this requires any change to
 * {@code KbPage}/{@code KbPageStore}.
 */
public class SyncSettings implements SyncState {

    private static final String CATEGORY = "Knowledge Base Sync";
    private static final String FOLDER_PATH_KEY = "folderPath";
    private static final String PAGE_PREFIX = "page.";

    private final ProgramUserData userData;

    public SyncSettings(Program program) {
        this.userData = program.getProgramUserData();
    }

    @Override
    public String getFolderPath() {
        return options().getString(FOLDER_PATH_KEY, null);
    }

    @Override
    public boolean isConfigured() {
        String path = getFolderPath();
        return path != null && !path.isEmpty();
    }

    /** Also clears every page's sync markers -- they refer to files in
     *  whatever folder was previously configured, which isn't necessarily
     *  this one. Must be called inside a transaction (see startTransaction). */
    public void setFolderPath(String path) {
        clearAllPageMarkers();
        options().setString(FOLDER_PATH_KEY, path);
    }

    /** Disables sync. Must be called inside a transaction. */
    public void clear() {
        clearAllPageMarkers();
        options().removeOption(FOLDER_PATH_KEY);
    }

    @Override
    public String getPageHash(String pageId) {
        return options().getString(PAGE_PREFIX + pageId + ".pageHash", null);
    }

    @Override
    public String getFileHash(String pageId) {
        return options().getString(PAGE_PREFIX + pageId + ".fileHash", null);
    }

    @Override
    public long getLastSyncedAt(String pageId) {
        return options().getLong(lastSyncedAtKey(pageId), 0L);
    }

    @Override
    public long getLastPushMtime(String pageId) {
        return options().getLong(lastPushMtimeKey(pageId), 0L);
    }

    @Override
    public void markSynced(String pageId, String pageHash, String fileHash, long fileMtime) {
        Options options = options();
        options.setString(PAGE_PREFIX + pageId + ".pageHash", pageHash);
        options.setString(PAGE_PREFIX + pageId + ".fileHash", fileHash);
        options.setLong(lastPushMtimeKey(pageId), fileMtime);
        options.removeOption(lastSyncedAtKey(pageId)); // replaced by pageHash
    }

    @Override
    public void clearPageMarkers(String pageId) {
        Options options = options();
        options.removeOption(lastSyncedAtKey(pageId));
        options.removeOption(lastPushMtimeKey(pageId));
        options.removeOption(PAGE_PREFIX + pageId + ".pageHash");
        options.removeOption(PAGE_PREFIX + pageId + ".fileHash");
    }

    private void clearAllPageMarkers() {
        Options options = options();
        for (String name : options.getOptionNames()) {
            if (name.startsWith(PAGE_PREFIX)) {
                options.removeOption(name);
            }
        }
    }

    @Override
    public int startTransaction() {
        return userData.startTransaction();
    }

    @Override
    public void endTransaction(int txId) {
        userData.endTransaction(txId);
    }

    private Options options() {
        return userData.getOptions(CATEGORY);
    }

    private static String lastSyncedAtKey(String pageId) {
        return PAGE_PREFIX + pageId + ".lastSyncedAt";
    }

    private static String lastPushMtimeKey(String pageId) {
        return PAGE_PREFIX + pageId + ".lastPushMtime";
    }
}
