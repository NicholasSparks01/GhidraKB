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

import kb.model.KbPage;

import java.util.List;

/**
 * Where {@link MarkdownSyncEngine} reads and writes pages: the Program
 * ({@link ProgramPageRepository}), or an in-memory store in tests.
 */
public interface PageRepository {

    List<KbPage> loadAll();

    /** Creates or updates the page. Inside {@link #begin}/{@link #end}. */
    void save(KbPage page);

    /** Inside {@link #begin}/{@link #end}. */
    void delete(String pageId);

    /** Starts a change (a Program transaction: one undo step). */
    int begin(String description);

    void end(int tx, boolean commit);
}
