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
package kb.mcp;

import ghidra.program.model.listing.Program;

import java.util.List;

/** The programs an agent can read: those open in a CodeBrowser with the
 *  Knowledge Base in it.
 *
 *  @param current the one used last; null if none is open */
public record OpenPrograms(List<Program> all, Program current) {

    public static final OpenPrograms NONE = new OpenPrograms(List.of(), null);
}
