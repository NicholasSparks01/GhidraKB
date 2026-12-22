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
// Makes a Knowledge Base page about the function at the cursor: its decompiled
// code, what it calls and what calls it. If there's a page about it already,
// says so and changes nothing.
//@category Knowledge Base

import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import ghidra.app.script.GhidraScript;
import ghidra.program.model.listing.Function;
import kb.api.KnowledgeBase;
import kb.api.Page;

public class KnowledgeBaseFunctionPageScript extends GhidraScript {

    @Override
    protected void run() throws Exception {
        Function function = currentAddress == null ? null : getFunctionContaining(currentAddress);
        if (function == null) {
            println("Put the cursor in a function first.");
            return;
        }
        KnowledgeBase kb = KnowledgeBase.of(currentProgram);
        List<Page> already = kb.pagesAbout(function);
        if (!already.isEmpty()) {
            println("Already in: " + already);
            return;
        }
        Page page = kb.create(function.getName(), null, """
                %s at %s

                ## What it does

                ## Calls

                %s

                ## Called by

                %s

                ## Code

                ![[decompile:%s]]
                """.formatted(kb.link(function), kb.link(function.getEntryPoint()),
                links(kb, function.getCalledFunctions(monitor)), links(kb, function.getCallingFunctions(monitor)),
                function.getEntryPoint()));
        kb.setStatus(page, "Not started");
        println("Made the page \"" + page.title() + "\".");
    }

    private static String links(KnowledgeBase kb, Set<Function> functions) {
        return functions.isEmpty() ? "None" : functions.stream()
                .sorted(Comparator.comparing(Function::getName)).map(f -> "- " + kb.link(f))
                .collect(Collectors.joining("\n"));
    }
}
