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
// Writes the whole Knowledge Base to one markdown file that can be read without
// Ghidra. Also works headless, with the file as its argument:
//   analyzeHeadless <project folder> <project> -process <program> -noanalysis
//     -readOnly -postScript KnowledgeBaseExportScript.java <file.md>
//@category Knowledge Base

import java.io.File;
import java.nio.file.Files;

import ghidra.app.script.GhidraScript;
import kb.api.KnowledgeBase;

public class KnowledgeBaseExportScript extends GhidraScript {

    @Override
    protected void run() throws Exception {
        File file = askFile("Export the Knowledge Base", "Export");
        KnowledgeBase kb = KnowledgeBase.of(currentProgram);
        Files.writeString(file.toPath(), kb.report(monitor));
        println("Exported " + kb.pages().size() + " pages to " + file);
    }
}
