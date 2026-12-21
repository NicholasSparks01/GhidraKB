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

/** One relationship in the Knowledge Graph, from one node id to another. */
public record GraphEdge(String from, String to, Relation relation) {

    public enum Relation {
        /** A page links to something. */
        LINKS("links to"),
        /** A page is filed above another. */
        SUBPAGE("has the sub-page"),
        /** A function calls another. */
        CALLS("calls"),
        /** A function uses a data type. */
        USES("uses"),
        /** A data type has a field of another; a function holds an address. */
        CONTAINS("contains"),
        /** A subsystem groups a function or data type. */
        MEMBER("includes");

        private final String verb;

        Relation(String verb) {
            this.verb = verb;
        }

        /** Reads as "from verb to". */
        public String verb() {
            return verb;
        }
    }
}
