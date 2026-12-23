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

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import ghidra.util.Msg;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * The Model Context Protocol, as far as a server that only has tools needs it:
 * takes the messages of a POST and answers them. No network here, see
 * {@link McpServer}.
 *
 * <p>Two generations of the protocol are in use. From {@value #MODERN} on, each
 * request says everything about itself in {@code params._meta}, repeated in part
 * in the headers. Before, a client began with {@code initialize}. What a request
 * has in it says which it is, and nothing is remembered between requests.
 */
public final class McpProtocol {

    static final String MODERN = "2026-07-28";
    private static final List<String> EARLIER = List.of("2025-11-25", "2025-06-18", "2025-03-26");
    private static final List<String> VERSIONS = List.of(MODERN, "2025-11-25", "2025-06-18", "2025-03-26");

    private static final String META = "io.modelcontextprotocol/";
    private static final int TOOLS_FRESH_FOR_MS = 5 * 60 * 1000;

    static final int PARSE_ERROR = -32700;
    static final int INVALID_REQUEST = -32600;
    static final int METHOD_NOT_FOUND = -32601;
    static final int INVALID_PARAMS = -32602;
    static final int INTERNAL_ERROR = -32603;
    static final int HEADER_MISMATCH = -32020;
    static final int UNSUPPORTED_VERSION = -32022;

    /** Something a client can call. */
    public interface Tool {
        String name();

        /** Its entry in the list of tools: name, description, inputSchema... */
        JsonObject definition();

        /** @return the result: {@code content}, and {@code isError} if it
         *         didn't work out
         *  @param client what the agent calls itself */
        JsonObject call(JsonObject arguments, String client);

        /** Whether it's listed. One that isn't can still be called, by
         *  whoever has an earlier list: it says why it's gone. */
        default boolean isOffered() {
            return true;
        }
    }

    /** Told of each call, on the thread that ran it. */
    public interface Listener {
        void called(String client, String tool, JsonObject arguments, boolean worked);
    }

    /** What to send back; {@code body} is null for nothing. */
    record Reply(int status, String body) {
    }

    /** Something wrong with the message itself. */
    private static final class Refused extends Exception {
        final int status;
        final int code;
        final JsonObject data;

        Refused(int status, int code, String message, JsonObject data) {
            super(message);
            this.status = status;
            this.code = code;
            this.data = data;
        }

        Refused(int status, int code, String message) {
            this(status, code, message, null);
        }
    }

    private final String version;
    private final Supplier<String> instructions;
    private final List<Tool> tools;
    private final Listener listener;
    private final Gson gson = new Gson();

    /** @param version GhidraKB's
     *  @param instructions for the agent: what this is for */
    public McpProtocol(String version, Supplier<String> instructions, List<Tool> tools, Listener listener) {
        this.version = version;
        this.instructions = instructions;
        this.tools = List.copyOf(tools);
        this.listener = listener;
    }

    /** @param header gives a header's value, or null */
    Reply post(UnaryOperator<String> header, String body) {
        JsonElement message;
        try {
            // Not JsonParser, which also takes what isn't JSON.
            message = gson.getAdapter(JsonElement.class).fromJson(body);
        } catch (java.io.IOException | JsonParseException | StackOverflowError e) {
            return failed(400, null, PARSE_ERROR, "That isn't JSON", null);
        }
        if (message instanceof JsonArray batch && header.apply("MCP-Protocol-Version") == null) {
            return batch(header, batch); // only 2025-03-26 has these
        }
        if (!(message instanceof JsonObject single)) {
            return failed(400, null, INVALID_REQUEST, "Send one JSON-RPC message", null);
        }
        return one(header, single);
    }

    private Reply batch(UnaryOperator<String> header, JsonArray messages) {
        if (messages.isEmpty() || messages.size() > 50) {
            return failed(400, null, INVALID_REQUEST, "A batch has 1 to 50 messages", null);
        }
        List<String> replies = new ArrayList<>();
        for (JsonElement m : messages) {
            Reply r = m instanceof JsonObject o ? one(header, o)
                    : failed(400, null, INVALID_REQUEST, "Not a JSON-RPC message", null);
            if (r.body() != null) {
                replies.add(r.body());
            }
        }
        return replies.isEmpty() ? new Reply(202, null) : new Reply(200, "[" + String.join(",", replies) + "]");
    }

    private Reply one(UnaryOperator<String> header, JsonObject message) {
        JsonElement id = message.get("id");
        try {
            String method = string(message, "method");
            if (!"2.0".equals(string(message, "jsonrpc"))) {
                throw new Refused(400, INVALID_REQUEST, "Not a JSON-RPC 2.0 message");
            }
            if (method == null) {
                if (message.has("result") || message.has("error")) {
                    return new Reply(202, null); // an answer; nothing was asked
                }
                throw new Refused(400, INVALID_REQUEST, "It has no method");
            }
            if (id == null) {
                return new Reply(202, null); // a notification; there's none to act on
            }
            if (!(id instanceof JsonPrimitive said) || said.isBoolean()) {
                id = null;
                throw new Refused(400, INVALID_REQUEST, "The id has to be a string or a number");
            }
            JsonElement params = message.get("params");
            if (params != null && !(params instanceof JsonObject)) {
                throw new Refused(400, INVALID_PARAMS, "params has to be an object");
            }
            JsonObject p = params == null ? new JsonObject() : (JsonObject) params;
            JsonObject meta = p.get("_meta") instanceof JsonObject m ? m : new JsonObject();
            boolean modern = isModern(header, method, meta);
            JsonObject result = modern ? modern(header, method, p, meta) : earlier(header, method, p);
            JsonObject answer = envelope(id);
            answer.add("result", result);
            return new Reply(200, gson.toJson(answer));
        } catch (Refused e) {
            return failed(e.status, id, e.code, e.getMessage(), e.data);
        } catch (RuntimeException | StackOverflowError e) {
            Msg.error(this, "Knowledge Base: an agent's request failed", e);
            return failed(500, id, INTERNAL_ERROR, "Something went wrong in GhidraKB; Ghidra's log has the details",
                    null);
        }
    }

    // -- from 2026-07-28

    private static boolean isModern(UnaryOperator<String> header, String method, JsonObject meta) {
        String said = header.apply("MCP-Protocol-Version");
        return meta.has(META + "protocolVersion") || method.equals("server/discover")
                || said != null && !EARLIER.contains(said.trim()) && !method.equals("initialize");
    }

    private JsonObject modern(UnaryOperator<String> header, String method, JsonObject params, JsonObject meta)
            throws Refused {
        String asked = string(meta, META + "protocolVersion");
        String said = header.apply("MCP-Protocol-Version");
        if (asked == null) {
            if (said != null && !VERSIONS.contains(said.trim())) {
                throw unsupported(said.trim());
            }
            throw new Refused(400, INVALID_PARAMS, "params._meta needs " + META + "protocolVersion");
        }
        same("MCP-Protocol-Version", said, asked);
        if (!asked.equals(MODERN)) {
            throw unsupported(asked);
        }
        if (!(meta.get(META + "clientCapabilities") instanceof JsonObject)) {
            throw new Refused(400, INVALID_PARAMS, "params._meta needs " + META + "clientCapabilities");
        }
        same("Mcp-Method", header.apply("Mcp-Method"), method);

        JsonObject result = switch (method) {
            case "server/discover" -> {
                JsonObject r = fresh();
                JsonArray versions = new JsonArray();
                VERSIONS.forEach(versions::add);
                r.add("supportedVersions", versions);
                r.add("capabilities", capabilities());
                r.addProperty("instructions", instructions.get());
                yield r;
            }
            case "tools/list" -> {
                JsonObject r = fresh();
                r.add("tools", list());
                yield r;
            }
            case "tools/call" -> {
                String name = string(params, "name");
                same("Mcp-Name", plain(header.apply("Mcp-Name")), name);
                yield call(name, params, client(meta.get(META + "clientInfo"), header));
            }
            default -> throw new Refused(404, METHOD_NOT_FOUND, "There's no method \"" + method + "\" here");
        };
        result.addProperty("resultType", "complete");
        JsonObject about = result.get("_meta") instanceof JsonObject m ? m : new JsonObject();
        about.add(META + "serverInfo", serverInfo());
        result.add("_meta", about);
        return result;
    }

    private static JsonObject fresh() {
        JsonObject r = new JsonObject();
        r.addProperty("ttlMs", TOOLS_FRESH_FOR_MS);
        r.addProperty("cacheScope", "private");
        return r;
    }

    /** What's in a header has to be what's in the message: others on the way
     *  may have gone by the header. */
    private static void same(String name, String header, String body) throws Refused {
        if (header == null) {
            throw new Refused(400, HEADER_MISMATCH, "The " + name + " header is missing");
        }
        if (!header.trim().equals(body)) {
            throw new Refused(400, HEADER_MISMATCH, "The " + name + " header isn't what the message says");
        }
    }

    /** Names that don't fit in a header are sent as {@code =?base64?...?=}. */
    private static String plain(String header) throws Refused {
        String h = header == null ? null : header.trim();
        if (h == null || !h.startsWith("=?base64?") || !h.endsWith("?=") || h.length() < 11) {
            return h;
        }
        try {
            return new String(Base64.getDecoder().decode(h.substring(9, h.length() - 2)), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new Refused(400, HEADER_MISMATCH, "The Mcp-Name header isn't valid base64");
        }
    }

    private static Refused unsupported(String version) {
        JsonObject data = new JsonObject();
        JsonArray supported = new JsonArray();
        VERSIONS.forEach(supported::add);
        data.add("supported", supported);
        data.addProperty("requested", version);
        return new Refused(400, UNSUPPORTED_VERSION, "Unsupported protocol version", data);
    }

    // -- before that

    private JsonObject earlier(UnaryOperator<String> header, String method, JsonObject params) throws Refused {
        switch (method) {
            case "initialize" -> {
                String asked = string(params, "protocolVersion");
                JsonObject r = new JsonObject();
                r.addProperty("protocolVersion", EARLIER.contains(asked) ? asked : EARLIER.get(0));
                r.add("capabilities", capabilities());
                r.add("serverInfo", serverInfo());
                r.addProperty("instructions", instructions.get());
                return r;
            }
            case "ping" -> {
                return new JsonObject();
            }
            case "tools/list" -> {
                JsonObject r = new JsonObject();
                r.add("tools", list());
                return r;
            }
            case "tools/call" -> {
                return call(string(params, "name"), params, client(null, header));
            }
            default -> throw new Refused(200, METHOD_NOT_FOUND, "There's no method \"" + method + "\" here");
        }
    }

    // -- both

    private JsonObject capabilities() {
        JsonObject c = new JsonObject();
        c.add("tools", new JsonObject());
        return c;
    }

    private JsonObject serverInfo() {
        JsonObject s = new JsonObject();
        s.addProperty("name", "ghidrakb");
        s.addProperty("title", "GhidraKB");
        s.addProperty("version", version);
        return s;
    }

    private JsonArray list() {
        JsonArray list = new JsonArray();
        tools.stream().filter(Tool::isOffered).forEach(t -> list.add(t.definition()));
        return list;
    }

    private JsonObject call(String name, JsonObject params, String client) throws Refused {
        Tool tool = tools.stream().filter(t -> t.name().equals(name)).findFirst().orElseThrow(
                () -> new Refused(200, INVALID_PARAMS, "Unknown tool: " + name));
        JsonElement arguments = params.get("arguments");
        if (arguments != null && !arguments.isJsonNull() && !(arguments instanceof JsonObject)) {
            throw new Refused(200, INVALID_PARAMS, "arguments has to be an object");
        }
        JsonObject given = arguments instanceof JsonObject a ? a : new JsonObject();
        JsonObject result = tool.call(given, client);
        if (listener != null) {
            listener.called(client, name, given,
                    !(result.get("isError") instanceof JsonPrimitive p) || !p.getAsBoolean());
        }
        return result;
    }

    private static String client(JsonElement info, UnaryOperator<String> header) {
        String name = info instanceof JsonObject i ? string(i, "name") : null;
        if (name == null || name.isBlank()) {
            String agent = header.apply("User-Agent");
            name = agent == null || agent.isBlank() ? "An agent" : agent.trim().split("[/\\s]")[0];
        }
        String line = name.replaceAll("[\\p{Cc}\\p{Cf}\\s]+", " ").trim();
        return line.length() > 40 ? line.substring(0, 40) : line;
    }

    private static String string(JsonObject o, String key) {
        return o.get(key) instanceof JsonPrimitive p && p.isString() ? p.getAsString() : null;
    }

    private static JsonObject envelope(JsonElement id) {
        JsonObject o = new JsonObject();
        o.addProperty("jsonrpc", "2.0");
        if (id != null) {
            o.add("id", id);
        }
        return o;
    }

    private Reply failed(int status, JsonElement id, int code, String message, JsonObject data) {
        JsonObject error = new JsonObject();
        error.addProperty("code", code);
        error.addProperty("message", message);
        if (data != null) {
            error.add("data", data);
        }
        JsonObject answer = envelope(id);
        answer.add("error", error);
        return new Reply(status, gson.toJson(answer));
    }
}
