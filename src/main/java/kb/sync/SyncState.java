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

/**
 * What {@link MarkdownSyncEngine} remembers between passes: the folder, and
 * per page what both sides looked like when they last agreed. Stored per
 * user in the Program ({@link SyncSettings}), or in memory in tests.
 */
public interface SyncState {

    String getFolderPath();

    default boolean isConfigured() {
        String path = getFolderPath();
        return path != null && !path.isEmpty();
    }

    /** {@link SyncHashes#page} of the page at its last sync, or null. */
    String getPageHash(String pageId);

    /** {@link SyncHashes#file} of its file at its last sync, or null. */
    String getFileHash(String pageId);

    /** Before content hashes (0.4.x and earlier): the page's lastModifiedAt
     *  at its last sync, or 0. Read only to carry old markers over. */
    long getLastSyncedAt(String pageId);

    /** The file's mtime at its last sync, or 0. */
    long getLastPushMtime(String pageId);

    /** Records that the page and its file agree. Inside a transaction. */
    void markSynced(String pageId, String pageHash, String fileHash, long fileMtime);

    /** Inside a transaction. */
    void clearPageMarkers(String pageId);

    int startTransaction();

    void endTransaction(int tx);
}
