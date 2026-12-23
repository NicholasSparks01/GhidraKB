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

import java.awt.Component;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.List;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;

import org.junit.Test;

import docking.ComponentProvider;
import docking.SplitPanel;
import generic.theme.GTheme;
import generic.theme.ThemeManager;
import generic.theme.builtin.FlatDarkTheme;
import generic.theme.builtin.FlatLightTheme;
import ghidra.app.services.GoToService;
import ghidra.framework.model.DomainFile;
import ghidra.program.database.ProgramBuilder;
import ghidra.program.model.data.BooleanDataType;
import ghidra.program.model.data.ByteDataType;
import ghidra.program.model.data.DataType;
import ghidra.program.model.data.PointerDataType;
import ghidra.program.model.data.StructureDataType;
import ghidra.program.model.data.UnsignedIntegerDataType;
import ghidra.program.model.data.VoidDataType;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.ParameterImpl;
import ghidra.program.model.listing.Program;
import ghidra.program.model.symbol.SourceType;
import kb.api.KnowledgeBase;
import kb.api.Page;
import kb.proposals.Proposal;
import kb.proposals.Proposals;
import kb.subsystem.MemberTargets;

/**
 * Not a test: draws the README's pictures into docs/images, from a small made-up
 * bootloader. {@code gradlew uiTest -PuiTests=Screenshots}
 */
public class Screenshots {

    private GhidraSession ghidra;

    @Test
    public void draw() throws Exception {
        ghidra = GhidraSession.get();
        ProgramBuilder b = new ProgramBuilder("bootloader.bin", "x86:LE:32:default", this);
        Program made = b.getProgram();
        int tx = made.startTransaction("make");
        code(b, made);
        made.getOptions(Program.PROGRAM_INFO).setBoolean("Analyzed", true);
        made.endTransaction(tx, true);
        Page main = pages(KnowledgeBase.of(made).signedAs("ann"), made);
        DomainFile file = ghidra.store(made, "bootloader.bin");
        b.dispose();
        if (made.isUsedBy(this)) {
            made.release(this);
        }
        Program program = ghidra.open(file);
        Window frame = SwingUtilities.getWindowAncestor(ghidra.panel().getComponent());
        GhidraSession.ui(() -> {
            for (ComponentProvider other : ghidra.tool.getWindowManager().getComponentProviders(
                    ComponentProvider.class)) {
                if (other.isVisible() && !List.of("Listing", "Decompiler", "Knowledge Base").contains(
                        other.getName())) {
                    other.setVisible(false);
                }
            }
            frame.setSize(1600, 900);
            frame.validate();
            SplitPanel split = null;
            for (Component c = ghidra.panel().getComponent(); c != null; c = c.getParent()) {
                split = c instanceof SplitPanel s ? s : split;
            }
            split.setDividerPosition(0.42f);
            frame.validate();
            ghidra.tool.getService(GoToService.class).goTo(program.getFunctionManager()
                    .getFunctionAt(b.addr("0x401200")).getEntryPoint());
            ghidra.tree().selectPage(main.id());
        });
        Thread.sleep(6000);
        save(frame, "panel");
        theme(new FlatDarkTheme());
        save(frame, "panel-dark");
        theme(new FlatLightTheme());
        ghidra.run("Dashboard");
        Thread.sleep(2000);
        save(ghidra.panel().getComponent(), "dashboard");
        ghidra.run("Subsystem Map");
        Thread.sleep(1500);
        Component graphs = ghidra.window("Knowledge Base Graphs").getComponent();
        Window window = SwingUtilities.getWindowAncestor(graphs);
        GhidraSession.ui(() -> {
            if (window != frame) {
                window.setSize(1000, 640);
                window.validate();
            }
        });
        ghidra.run("Subsystem Map");
        Thread.sleep(1500);
        save(graphs, "subsystems");
        ghidra.run("Knowledge Graph");
        Thread.sleep(3500);
        save(graphs, "graph");
        proposals(program, main.id());
        ghidra.discard(program);
        welcome(frame);
    }

    private void welcome(Window frame) throws Exception {
        ProgramBuilder b = new ProgramBuilder("fresh.bin", "x86:LE:32:default", this);
        Program made = b.getProgram();
        int tx = made.startTransaction("make");
        code(b, made);
        made.getOptions(Program.PROGRAM_INFO).setBoolean("Analyzed", true);
        made.endTransaction(tx, true);
        DomainFile file = ghidra.store(made, "fresh.bin");
        b.dispose();
        if (made.isUsedBy(this)) {
            made.release(this);
        }
        Program program = ghidra.open(file);
        ghidra.tool.getService(GoToService.class).goTo(program.getAddressFactory().getAddress("401200"));
        Thread.sleep(2000);
        save(ghidra.panel().getComponent(), "welcome");
        ghidra.dialog("About GhidraKB", "About GhidraKB", d -> {
            write(d.getComponent(0), new File("build/about.png")); // only to look at
            GhidraSession.press(d, "Close");
        });
        ghidra.discard(program);
    }

    private void proposals(Program program, String header) throws Exception {
        Proposals proposals = new Proposals(program);
        proposals.add(Proposal.edit("claude-code", "crc32_update is called with 0x1D0F, and before that with the "
                + "version field", List.of("[[function:verify_header]]", "[[datatype:/FwHeader]]"), header,
                "Firmware header", List.of(new Proposal.Edit("and checks the image after it.",
                        "and checks the version field and the image after it.")), "", List.of("crc"), List.of(), ""));
        proposals.add(Proposal.page("claude-code", "Nothing describes how errors are reported",
                List.of("[[function:log_error]]"), "Error messages", null, "[[function:log_error]] sends them over the "
                        + "[[page:UART]].\n", List.of(), "needs-review"));
        proposals.add(Proposal.subsystem("codex", "Both only write to the UART", List.of(), null, "Serial", "",
                List.of(MemberTargets.of(program.getFunctionManager().getFunctionAt(
                        program.getAddressFactory().getAddress("401200"))))));
        ghidra.run("Agent Proposals");
        Component panel = ghidra.window("Agent Proposals").getComponent();
        GhidraSession.until("it's open", panel::isShowing);
        GhidraSession.ui(() -> {
            Window window = SwingUtilities.getWindowAncestor(panel);
            window.setSize(860, 460);
            window.validate();
        });
        Thread.sleep(1500);
        save(panel, "proposals");
    }

    private static void theme(GTheme theme) throws Exception {
        GhidraSession.ui(() -> ThemeManager.getInstance().setTheme(theme));
        Thread.sleep(4000);
    }

    private static void save(Component c, String name) throws Exception {
        GhidraSession.ui(() -> write(c, new File("docs/images", name + ".png")));
    }

    private static void write(Component c, File to) throws Exception {
        to.getParentFile().mkdirs();
        BufferedImage image = new BufferedImage(c.getWidth(), c.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(c.getBackground());
        g.fillRect(0, 0, c.getWidth(), c.getHeight());
        c.printAll(g);
        g.dispose();
        ImageIO.write(image, "png", to);
    }

    private static void code(ProgramBuilder b, Program p) throws Exception {
        b.createMemory("flash", "0x400000", 0x10000);
        DataType uint = UnsignedIntegerDataType.dataType;
        StructureDataType header = new StructureDataType("FwHeader", 0);
        header.add(uint, "magic", "\"FWUP\"");
        header.add(uint, "version", null);
        header.add(uint, "length", "of the image after it");
        header.add(uint, "crc", "seed 0x1D0F");

        function(b, p, "main", "0x401000", "68 00 20 40 00 e8 f6 01 00 00 83 c4 04 85 c0 74 06 e8 ea 02 00 00 c3 "
                + "e8 e4 03 00 00 c3", VoidDataType.dataType);
        function(b, p, "crc32_update", "0x401100", "55 8b ec 8b 45 08 0f b6 4d 0c 33 c1 b9 08 00 00 00 d1 e8 73 05 "
                + "35 20 83 b8 ed 49 75 f4 5d c3", uint, new ParameterImpl("crc", uint, p),
                new ParameterImpl("value", ByteDataType.dataType, p));
        function(b, p, "verify_header", "0x401200", "55 8b ec 56 57 8b 75 08 33 ff b8 0f 1d 00 00 3b 7e 08 73 12 "
                + "0f b6 4c 3e 10 51 50 e8 e0 fe ff ff 83 c4 08 47 eb e9 33 c9 3b 46 0c 0f 94 c1 8b c1 5f 5e 5d c3",
                BooleanDataType.dataType, new ParameterImpl("header", new PointerDataType(header), p));
        function(b, p, "load_image", "0x401300", "c7 05 00 30 40 00 02 00 00 00 e8 f1 01 00 00 c3",
                VoidDataType.dataType);
        function(b, p, "log_error", "0x401400", "c7 05 00 30 40 00 ff ff ff ff e8 f1 00 00 00 c3",
                VoidDataType.dataType);
        function(b, p, "uart_send", "0x401500", "a1 00 40 40 00 a8 20 74 f7 c3", VoidDataType.dataType);
        b.createLabel("0x402000", "g_image");
        b.createLabel("0x403000", "g_boot_state");
        b.createLabel("0x404000", "UART_STATUS");
    }

    private static void function(ProgramBuilder b, Program p, String name, String at, String bytes, DataType returns,
            ParameterImpl... parameters) throws Exception {
        b.setBytes(at, bytes, true);
        b.createFunction(at);
        Function f = p.getFunctionManager().getFunctionAt(b.addr(at));
        f.setName(name, SourceType.USER_DEFINED);
        f.updateFunction("__cdecl", new ghidra.program.model.listing.ReturnParameterImpl(returns, p),
                List.of(parameters), Function.FunctionUpdateType.DYNAMIC_STORAGE_ALL_PARAMS, true,
                SourceType.USER_DEFINED);
    }

    private static Page pages(KnowledgeBase kb, Program p) {
        Page boot = kb.create("Boot sequence", null, """
                [[function:main]] checks the image in flash, then starts it.

                ```mermaid
                flowchart LR
                    A[main] --> B{verify_header}
                    B -->|good| C[load_image]
                    B -->|bad| D[log_error]
                ```

                - [x] Find the entry point
                - [x] Work out the header
                - [ ] Where does it go after a bad image?
                """, "status/in-progress", "boot");
        Page header = kb.create("Firmware header", boot, """
                [[function:verify_header]] takes a [[datatype:/FwHeader]] and checks the image after it.

                > [!warning] Not the usual CRC-32
                > It starts from **0x1D0F** and leaves out the last inversion, so common tools
                > get a different value.

                ![[struct:/FwHeader]]

                ![[decompile:verify_header]]

                [[function:crc32_update]] is the usual one, a bit at a time. What happens to a bad image is in
                [[page:Boot sequence]].
                """, "status/done", "crypto", "format");
        kb.create("Checksum", boot, "[[function:crc32_update]] has the polynomial 0xEDB88320.\n\n- [ ] Write a script "
                + "that fixes an image's checksum\n", "status/needs-review", "crypto");
        kb.create("UART", null, "[[function:uart_send]] waits for bit 5 of [[symbol:UART_STATUS]].\n\n- [ ] Find the "
                + "baud rate\n", "status/not-started", "hardware");
        var functions = p.getFunctionManager();
        java.util.function.Function<String, Function> at = a -> functions.getFunctionAt(
                p.getAddressFactory().getAddress(a));
        kb.addTo(kb.createSubsystem("Startup", "What runs first"), at.apply("401000"), at.apply("401300"));
        kb.addTo(kb.addTo(kb.createSubsystem("Image check", "Header and checksum"), at.apply("401100"),
                at.apply("401200")), p.getDataTypeManager().getDataType("/FwHeader"));
        kb.addTo(kb.createSubsystem("Serial", "Logging over the UART"), at.apply("401400"), at.apply("401500"));
        return header;
    }
}
