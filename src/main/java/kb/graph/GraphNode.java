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
package kb.graph;

import kb.model.KbReference;

/**
 * One thing in the Knowledge Graph.
 *
 * @param id unique in the graph, and the same from one build to the next
 *        (so a rebuilt graph keeps its layout and selection)
 * @param label short name drawn beside the node
 * @param detail one line for the tooltip (an address, a path...)
 * @param ref how to open it; null for a subsystem, which isn't a kb-link
 *        target
 */
public record GraphNode(String id, Kind kind, String label, String detail, KbReference ref) {

    public enum Kind {
        PAGE("Pages"),
        FUNCTION("Functions"),
        DATATYPE("Data types"),
        SYMBOL("Symbols"),
        ADDRESS("Addresses"),
        BOOKMARK("Bookmarks"),
        SUBSYSTEM("Subsystems");

        private final String plural;

        Kind(String plural) {
            this.plural = plural;
        }

        public String plural() {
            return plural;
        }
    }
}
