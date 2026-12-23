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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Both generations of the protocol, message by message. The official
 *  conformance tests run in CI, see {@link McpTestServer}. */
public class McpProtocolTest {

    private static final String META = "\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\","
            + "\"io.modelcontextprotocol/clientCapabilities\":{},"
            + "\"io.modelcontextprotocol/clientInfo\":{\"name\":\"tester\",\"version\":\"1\"}}";

    private final List<String> calls = new ArrayList<>();
    private final McpProtocol protocol = new McpProtocol("v9", () -> "Read this.", List.of(new TextTool("echo", "Echo",
            "Says it back", List.of(TextTool.Parameter.needed("text", "What to say"),
                    TextTool.Parameter.number("times", "How often", 1, 3)), a -> {
                        if (a.text("text").equals("crash")) {
                            throw new IllegalStateException("on purpose");
                        }
                        if (a.text("text").equals("problem")) {
                            throw new TextTool.Problem("No such thing");
                        }
                        return a.text("text").repeat(a.number("times", 1));
                    })), (client, tool, arguments, worked) -> calls.add(client + " " + tool + " " + arguments + " "
                            + worked));

    private final Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    private McpProtocol.Reply send(String body) {
        return protocol.post(headers::get, body);
    }

    private JsonObject json(McpProtocol.Reply reply) {
        return JsonParser.parseString(reply.body()).getAsJsonObject();
    }

    private McpProtocol.Reply modern(String method, String params) {
        headers.put("MCP-Protocol-Version", "2026-07-28");
        headers.put("Mcp-Method", method);
        return send("{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"" + method + "\",\"params\":{"
                + (params.isEmpty() ? "" : params + ",") + META + "}}");
    }

    private void assertError(int status, int code, McpProtocol.Reply reply) {
        assertEquals(reply.body(), status, reply.status());
        assertEquals(code, json(reply).getAsJsonObject("error").get("code").getAsInt());
    }

    private static String text(JsonObject result) {
        return result.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString();
    }

    // -- from 2026-07-28

    @Test
    public void saysWhatItIs() {
        McpProtocol.Reply reply = modern("server/discover", "");
        assertEquals(200, reply.status());
        assertEquals(7, json(reply).get("id").getAsInt());
        JsonObject r = json(reply).getAsJsonObject("result");
        assertEquals("complete", r.get("resultType").getAsString());
        assertEquals("2026-07-28", r.getAsJsonArray("supportedVersions").get(0).getAsString());
        assertEquals("{\"tools\":{}}", r.get("capabilities").toString());
        assertEquals("Read this.", r.get("instructions").getAsString());
        assertEquals("private", r.get("cacheScope").getAsString());
        assertTrue(r.get("ttlMs").getAsInt() > 0);
        assertEquals("v9", r.getAsJsonObject("_meta").getAsJsonObject("io.modelcontextprotocol/serverInfo")
                .get("version").getAsString());
    }

    @Test
    public void listsItsTools() {
        JsonObject r = json(modern("tools/list", "")).getAsJsonObject("result");
        JsonObject tool = r.getAsJsonArray("tools").get(0).getAsJsonObject();
        assertEquals("echo", tool.get("name").getAsString());
        assertEquals("{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\",\"description\":\"What to say\"},"
                + "\"times\":{\"type\":\"integer\",\"description\":\"How often\",\"minimum\":1,\"maximum\":3}},"
                + "\"required\":[\"text\"],\"additionalProperties\":false}", tool.get("inputSchema").toString());
        assertTrue(tool.getAsJsonObject("annotations").get("readOnlyHint").getAsBoolean());
    }

    @Test
    public void callsATool() {
        headers.put("Mcp-Name", "echo");
        JsonObject r = json(modern("tools/call", "\"name\":\"echo\",\"arguments\":{\"text\":\"hi\",\"times\":2}"))
                .getAsJsonObject("result");
        assertEquals("hihi", text(r));
        assertFalse(r.get("isError").getAsBoolean());
        assertEquals(List.of("tester echo {\"text\":\"hi\",\"times\":2} true"), calls);

        headers.put("Mcp-Name", "=?base64?ZWNobw==?=");
        assertEquals(200, modern("tools/call", "\"name\":\"echo\",\"arguments\":{\"text\":\"hi\"}").status());
        headers.put("Mcp-Name", "=?base64?ZWN!bw?=");
        assertError(400, -32020, modern("tools/call", "\"name\":\"echo\",\"arguments\":{\"text\":\"hi\"}"));
    }

    /** What the agent got wrong is for it to read, and put right. */
    @Test
    public void explainsWhatsWrongWithACall() {
        headers.put("Mcp-Name", "echo");
        for (Map.Entry<String, String> e : Map.of(
                "{}", "echo needs text: What to say",
                "{\"text\":\"\"}", "echo needs text: What to say",
                "{\"text\":5}", "text has to be text",
                "{\"text\":\"a\",\"times\":\"2\"}", "times has to be a number",
                "{\"text\":\"a\",\"times\":9}", "times has to be from 1 to 3",
                "{\"text\":\"a\",\"other\":1}", "echo has no argument \"other\". It takes: text, times",
                "{\"text\":[]}", "text has to be text",
                "{\"text\":\"problem\"}", "No such thing").entrySet()) {
            JsonObject r = json(modern("tools/call", "\"name\":\"echo\",\"arguments\":" + e.getKey()))
                    .getAsJsonObject("result");
            assertEquals(e.getValue(), text(r));
            assertTrue(r.get("isError").getAsBoolean());
        }
    }

    @Test
    public void headersHaveToMatch() {
        headers.put("Mcp-Name", "other");
        assertError(400, -32020, modern("tools/call", "\"name\":\"echo\",\"arguments\":{\"text\":\"hi\"}"));
        headers.remove("Mcp-Name");
        assertError(400, -32020, modern("tools/call", "\"name\":\"echo\",\"arguments\":{\"text\":\"hi\"}"));
        String list = "{\"jsonrpc\":\"2.0\",\"id\":\"a\",\"method\":\"tools/list\",\"params\":{" + META + "}}";
        headers.put("Mcp-Method", "TOOLS/LIST");
        assertError(400, -32020, send(list));
        headers.remove("Mcp-Method");
        assertError(400, -32020, send(list));
        headers.put("Mcp-Method", " tools/list ");
        assertEquals(200, send(list).status());
        headers.put("MCP-Protocol-Version", "2025-11-25");
        assertError(400, -32020, send(list));
        headers.remove("MCP-Protocol-Version");
        assertError(400, -32020, send(list));
        assertEquals("a", json(send(list)).get("id").getAsString());
        assertEquals("nothing was run", List.of(), calls);
    }

    @Test
    public void aLaterVersionIsRefusedWithTheOnesThereAre() {
        headers.put("MCP-Protocol-Version", "2031-01-01");
        headers.put("Mcp-Method", "tools/list");
        McpProtocol.Reply reply = send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{"
                + META.replace("2026-07-28", "2031-01-01") + "}}");
        assertError(400, -32022, reply);
        JsonObject data = json(reply).getAsJsonObject("error").getAsJsonObject("data");
        assertEquals("2031-01-01", data.get("requested").getAsString());
        assertEquals("2026-07-28", data.getAsJsonArray("supported").get(0).getAsString());
        assertError(400, -32022, send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"));
    }

    @Test
    public void whatEachRequestHasToSay() {
        headers.put("MCP-Protocol-Version", "2026-07-28");
        headers.put("Mcp-Method", "server/discover");
        assertError(400, -32602, send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"server/discover\"}"));
        assertError(400, -32602, send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"server/discover\",\"params\":"
                + "{\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\"}}}"));
    }

    @Test
    public void otherMethodsArentThere() {
        for (String m : List.of("initialize", "ping", "logging/setLevel", "subscriptions/listen", "resources/list")) {
            assertError(404, -32601, modern(m, ""));
        }
        headers.put("Mcp-Name", "nope");
        assertError(200, -32602, modern("tools/call", "\"name\":\"nope\""));
    }

    // -- before that

    @Test
    public void anEarlierClientConnects() {
        for (Map.Entry<String, String> e : Map.of("2025-11-25", "2025-11-25", "2025-06-18", "2025-06-18",
                "2025-03-26", "2025-03-26", "2024-11-05", "2025-11-25").entrySet()) {
            JsonObject r = json(send("{\"jsonrpc\":\"2.0\",\"id\":0,\"method\":\"initialize\",\"params\":"
                    + "{\"protocolVersion\":\"" + e.getKey() + "\",\"capabilities\":{},\"clientInfo\":{\"name\":\"old\"}}}"))
                            .getAsJsonObject("result");
            assertEquals(e.getValue(), r.get("protocolVersion").getAsString());
            assertEquals("ghidrakb", r.getAsJsonObject("serverInfo").get("name").getAsString());
            assertFalse("that's for later clients", r.has("resultType"));
        }
        headers.put("MCP-Protocol-Version", "2025-11-25");
        headers.put("User-Agent", "old-client/3.1 (x)");
        McpProtocol.Reply noted = send("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");
        assertEquals(202, noted.status());
        assertNull(noted.body());
        assertEquals(1, json(send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}")).getAsJsonObject("result")
                .getAsJsonArray("tools").size());
        assertEquals("{}", json(send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}")).get("result").toString());
        assertEquals("hi", text(json(send("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":"
                + "{\"name\":\"echo\",\"arguments\":{\"text\":\"hi\"}}}")).getAsJsonObject("result")));
        assertEquals(List.of("old-client echo {\"text\":\"hi\"} true"), calls);
        assertError(200, -32601, send("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"prompts/list\"}"));
        assertError(200, -32602, send("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"x\"}}"));
    }

    @Test
    public void severalAtOnceFromTheEarliestClients() {
        McpProtocol.Reply reply = send("[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"},"
                + "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"},"
                + "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"nope\"}]");
        assertEquals(200, reply.status());
        JsonArray all = JsonParser.parseString(reply.body()).getAsJsonArray();
        assertEquals(2, all.size());
        assertEquals(2, all.get(1).getAsJsonObject().get("id").getAsInt());
        headers.put("MCP-Protocol-Version", "2025-11-25");
        assertError(400, -32600, send("[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}]"));
    }

    // -- anything else

    @Test
    public void nonsense() {
        assertError(400, -32700, send("not json"));
        assertError(400, -32700, send("{unquoted: 1}"));
        assertError(400, -32600, send("5"));
        assertError(400, -32600, send("[]"));
        assertError(400, -32600, send("{\"id\":1,\"method\":\"ping\"}"));
        assertError(400, -32600, send("{\"jsonrpc\":\"2.0\",\"id\":1}"));
        assertError(400, -32600, send("{\"jsonrpc\":\"2.0\",\"id\":null,\"method\":\"ping\"}"));
        assertError(400, -32600, send("{\"jsonrpc\":\"2.0\",\"id\":{},\"method\":\"ping\"}"));
        assertError(400, -32602, send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\",\"params\":[]}"));
        int deep = 200_000;
        assertTrue(send("[".repeat(deep) + "]".repeat(deep)).status() >= 400);
    }

    @Test
    public void aCrashIsAnError() {
        assertError(500, -32603, send("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":"
                + "{\"name\":\"echo\",\"arguments\":{\"text\":\"crash\"}}}"));
    }

    @Test
    public void setupsHaveTheAddressAndTheToken() {
        for (ClientSetup c : ClientSetup.values()) {
            String text = c.text("http://127.0.0.1:1/mcp", "TOKEN");
            assertTrue(text, text.contains("http://127.0.0.1:1/mcp") && text.contains("Bearer TOKEN\""));
            if (text.startsWith("{")) {
                JsonObject server = JsonParser.parseString(text).getAsJsonObject().getAsJsonObject("mcpServers")
                        .getAsJsonObject("ghidrakb");
                assertEquals("http", server.get("type").getAsString());
            }
        }
    }
}
