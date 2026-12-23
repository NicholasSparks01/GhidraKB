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
import kb.model.KbPage;
import kb.storage.KbPageStore;

import java.util.List;

/** Pages stored in a Program (see {@link KbPageStore}). */
public final class ProgramPageRepository implements PageRepository {

    private final Program program;
    private KbPageStore store;

    public ProgramPageRepository(Program program) {
        this.program = program;
        this.store = new KbPageStore(program);
    }

    @Override
    public List<KbPage> loadAll() {
        return store.loadAll();
    }

    @Override
    public void save(KbPage page) {
        store.save(page);
    }

    @Override
    public void delete(String pageId) {
        store.delete(pageId);
    }

    @Override
    public int begin(String description) {
        store = new KbPageStore(program); // it reads the history once
        return program.startTransaction(description);
    }

    @Override
    public void end(int tx, boolean commit) {
        program.endTransaction(tx, commit);
    }
}
