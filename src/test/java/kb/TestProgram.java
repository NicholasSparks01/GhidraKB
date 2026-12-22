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

import ghidra.GhidraApplicationLayout;
import ghidra.framework.Application;
import ghidra.framework.ApplicationConfiguration;
import ghidra.program.database.ProgramBuilder;
import ghidra.program.model.data.DataType;
import ghidra.program.model.data.PointerDataType;
import ghidra.program.model.data.StructureDataType;
import ghidra.program.model.data.VoidDataType;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.ParameterImpl;
import ghidra.program.model.listing.Program;
import ghidra.util.classfinder.ClassSearcher;
import ghidra.util.task.TaskMonitor;

/**
 * A small real program, in memory, for tests of what reads and writes one:
 *
 * <pre>
 * main -> parse_header -> read_block -> uart_send
 *      -> update        -> uart_send, log_msg
 * parse_header(FwHeader *)   uart_send(UartFrame *)
 * FwHeader has a Version field
 * </pre>
 */
public final class TestProgram implements AutoCloseable {

    public final ProgramBuilder builder;
    public final Program program;

    public TestProgram() throws Exception {
        if (!Application.isInitialized()) {
            // Not HeadlessGhidraApplicationConfiguration: from Ghidra 12 that
            // installs a serialization filter, which Gradle's test process has
            // already settled, and then ends the process.
            ApplicationConfiguration config = new ApplicationConfiguration();
            config.setInitializeLogging(false);
            Application.initializeApplication(new GhidraApplicationLayout(), config);
            ClassSearcher.search(TaskMonitor.DUMMY);
        }
        builder = new ProgramBuilder("firmware.bin", "x86:LE:32:default", this);
        program = builder.getProgram();
        builder.createMemory("text", "0x400000", 0x10000);

        StructureDataType version = new StructureDataType("Version", 4);
        StructureDataType header = new StructureDataType("FwHeader", 0);
        header.add(version, "version", null);
        StructureDataType frame = new StructureDataType("UartFrame", 8);

        function("main", 0x401000, null);
        function("parse_header", 0x401100, header);
        function("read_block", 0x401200, null);
        function("update", 0x401300, null);
        function("uart_send", 0x401400, frame);
        function("log_msg", 0x401500, null);
        call(0x401000, 0x401100);
        call(0x401004, 0x401300);
        call(0x401100, 0x401200);
        call(0x401200, 0x401400);
        call(0x401300, 0x401400);
        call(0x401304, 0x401500);
        builder.createLabel("0x402000", "g_config");
        builder.createBookmark("0x401100", "Note", "Boot", "header parsing");
    }

    private void function(String name, long at, DataType parameter) throws Exception {
        String entry = "0x" + Long.toHexString(at);
        if (parameter == null) {
            builder.createEmptyFunction(name, entry, 0x40, VoidDataType.dataType);
        } else {
            builder.createEmptyFunction(name, entry, 0x40, VoidDataType.dataType,
                    new ParameterImpl("p", new PointerDataType(parameter), program));
        }
    }

    private void call(long from, long to) {
        builder.createMemoryReference("0x" + Long.toHexString(from), "0x" + Long.toHexString(to),
                ghidra.program.model.symbol.RefType.UNCONDITIONAL_CALL,
                ghidra.program.model.symbol.SourceType.USER_DEFINED);
    }

    /** Adds a function with real code, to disassemble and decompile:
     *  {@code void add_five() { g_config += 5; log_msg(); }}, at 0x403000. */
    public Function withCode() throws Exception {
        // push ebp; mov ebp,esp; add dword ptr [g_config],5; call log_msg;
        // mov esp,ebp; pop ebp; ret
        builder.setBytes("0x403000", "55 8b ec 83 05 00 20 40 00 05 e8 f1 e4 ff ff 8b e5 5d c3", true);
        builder.createFunction("0x403000");
        Function f = program.getFunctionManager().getFunctionAt(builder.addr("0x403000"));
        change(() -> f.setName("add_five", ghidra.program.model.symbol.SourceType.USER_DEFINED));
        return f;
    }

    public Function function(String name) {
        return kb.storage.KbTargets.findFunction(program, name);
    }

    public DataType type(String path) {
        return program.getDataTypeManager().getDataType(path);
    }

    public interface Work {
        void run() throws Exception;
    }

    /** Changes the program, as one undo step. */
    public void change(Work work) throws Exception {
        int tx = program.startTransaction("test");
        try {
            work.run();
        } finally {
            program.endTransaction(tx, true);
        }
    }

    @Override
    public void close() {
        builder.dispose();
        if (!program.isClosed() && program.isUsedBy(this)) {
            program.release(this);
        }
    }
}
