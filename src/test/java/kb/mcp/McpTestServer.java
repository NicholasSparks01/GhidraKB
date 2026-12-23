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

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import kb.TestProgram;
import kb.api.KnowledgeBase;
import kb.api.Page;

import java.util.ArrayList;
import java.util.List;

/**
 * The server with a small program behind it, to try real clients on: see
 * {@code gradlew mcpTestServer}. With {@code conformance}, it also has the tools
 * that MCP's own conformance tests call; everything else is as people get it.
 */
public final class McpTestServer {

    private record Fixture(String name, String result) implements McpProtocol.Tool {
        @Override
        public JsonObject definition() {
            return JsonParser.parseString("{\"name\":\"" + name + "\",\"description\":\"For the conformance tests\","
                    + "\"inputSchema\":{\"type\":\"object\"}}").getAsJsonObject();
        }

        @Override
        public JsonObject call(JsonObject arguments, String client) {
            return JsonParser.parseString(result).getAsJsonObject();
        }
    }

    // One dot, and a moment of silence
    private static final String IMAGE = "{\"type\":\"image\",\"mimeType\":\"image/png\",\"data\":\"iVBORw0KGgoAAAANSUhEUgAA"
            + "AAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==\"}";
    private static final String AUDIO = "{\"type\":\"audio\",\"mimeType\":\"audio/wav\",\"data\":\"UklGRiYAAABXQVZFZm10IBAA"
            + "AAABAAEAQB8AAAB9AAACABAAZGF0YQIAAAAAAA==\"}";
    private static final String TEXT = "{\"type\":\"text\",\"text\":\"This is a simple text response for testing.\"}";
    private static final String RESOURCE = "{\"type\":\"resource\",\"resource\":{\"uri\":\"test://embedded-resource\","
            + "\"mimeType\":\"text/plain\",\"text\":\"This is an embedded resource content.\"}}";

    private static final List<McpProtocol.Tool> FIXTURES = List.of(
            new Fixture("test_simple_text", content(TEXT)),
            new Fixture("test_image_content", content(IMAGE)),
            new Fixture("test_audio_content", content(AUDIO)),
            new Fixture("test_embedded_resource", content(RESOURCE)),
            new Fixture("test_multiple_content_types", content(TEXT + "," + IMAGE + ","
                    + RESOURCE.replace("embedded-resource", "mixed-content-resource"))),
            new Fixture("test_error_handling", content("{\"type\":\"text\",\"text\":\"This tool intentionally returns an "
                    + "error for testing\"}").replace("]}", "],\"isError\":true}")));

    private static String content(String blocks) {
        return "{\"content\":[" + blocks + "]}";
    }

    /** {@code <port> <token> [conformance]}; runs until it's stopped. */
    public static void main(String[] args) throws Exception {
        TestProgram t = new TestProgram();
        KnowledgeBase kb = KnowledgeBase.of(t.program).signedAs("ann");
        Page boot = kb.create("Boot", null, "Starts in [[function:main]].\n\n- [x] Entry\n- [ ] Clock setup\n",
                "status/in-progress", "firmware");
        kb.create("Firmware header", boot, "[[function:parse_header]] reads a [[datatype:/FwHeader]] from flash.\n\n"
                + "The checksum is a CRC-32 with the seed 0x1D0F.", "crypto");
        kb.addTo(kb.createSubsystem("Loader", "Reads the image."), t.function("parse_header"),
                t.function("read_block"));
        OpenPrograms open = new OpenPrograms(List.of(t.program), t.program);
        List<McpProtocol.Tool> tools = new ArrayList<>(KbTools.of(() -> open, () -> true));
        if (args.length > 2 && args[2].equals("conformance")) {
            tools.addAll(FIXTURES);
        }
        McpServer server = McpServer.start(Integer.parseInt(args[0]), args[1], new McpProtocol("test",
                () -> KbTools.instructions(true), tools, (client, tool, arguments, worked) -> System.out.println("CALL " + client
                        + ": " + tool + " " + arguments + (worked ? "" : " (failed)"))));
        System.out.println("READY " + server.url());
        Thread.currentThread().join();
    }
}
