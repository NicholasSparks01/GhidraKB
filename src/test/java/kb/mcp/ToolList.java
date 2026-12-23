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

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Map;

/** The tools for agents, for kb.CompatibilityTest: names, arguments and what kind
 *  each is. How they're described can change. */
public final class ToolList {

    private ToolList() {
    }

    public static String describe() {
        StringBuilder s = new StringBuilder();
        for (McpProtocol.Tool tool : KbTools.of(() -> null, () -> true)) {
            JsonObject definition = tool.definition();
            JsonObject schema = definition.getAsJsonObject("inputSchema");
            String needed = schema.has("required") ? schema.get("required").toString() : "[]";
            s.append(tool.name()).append('\n');
            for (Map.Entry<String, JsonElement> e : schema.getAsJsonObject("properties").entrySet()) {
                JsonObject p = e.getValue().getAsJsonObject().deepCopy();
                p.remove("description");
                s.append("  ").append(e.getKey()).append(needed.contains('"' + e.getKey() + '"') ? " (needed) " : " ")
                        .append(p).append('\n');
            }
        }
        return s.toString();
    }
}
