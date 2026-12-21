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
import kb.discovery.KnowledgeMap;
import kb.links.LinkCompletion;
import kb.model.KbPage;
import kb.model.KbReference;

import java.util.List;

/** What the graph window needs from the rest of the Knowledge Base. */
interface GraphHost {

    /** The open program, or null. */
    Program program();

    List<KbPage> pages();

    /** Safe from any thread. */
    KnowledgeMap knowledgeMap(Program program, List<KbPage> pages);

    /** Goes to a function, type, address...; opens a page in the panel. */
    void openReference(KbReference ref);

    /** Starts a page about the function at this address. */
    void onDocumentFunction(String address);

    List<LinkCompletion.Candidate> suggestLinks(KbReference.Type type, String query, int limit);

    void linkSuggestionsDone();

    /** Pages were changed from outside the panel: reload it. */
    void pagesChangedElsewhere();
}
