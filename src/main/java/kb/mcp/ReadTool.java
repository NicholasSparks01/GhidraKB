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

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.List;
import java.util.Locale;

/** A tool that only reads, and answers with text. */
final class ReadTool implements McpProtocol.Tool {

    /** One of a tool's arguments. {@code min} and {@code max} are for numbers. */
    record Parameter(String name, boolean number, boolean required, String description, int min, int max) {

        static Parameter text(String name, String description) {
            return new Parameter(name, false, false, description, 0, 0);
        }

        static Parameter needed(String name, String description) {
            return new Parameter(name, false, true, description, 0, 0);
        }

        static Parameter number(String name, String description, int min, int max) {
            return new Parameter(name, true, false, description, min, max);
        }
    }

    /** Says why it didn't work out, in words the agent can act on. */
    static final class Problem extends Exception {
        Problem(String message) {
            super(message);
        }
    }

    /** The arguments of one call, checked. */
    static final class Arguments {
        private final JsonObject given;

        private Arguments(JsonObject given) {
            this.given = given;
        }

        /** Null if it isn't given. */
        String text(String name) {
            JsonElement e = given.get(name);
            return e == null || e.isJsonNull() || e.getAsString().isBlank() ? null : e.getAsString().trim();
        }

        int number(String name, int otherwise) {
            JsonElement e = given.get(name);
            return e == null || e.isJsonNull() ? otherwise : (int) e.getAsDouble();
        }
    }

    interface Work {
        String run(Arguments arguments) throws Problem;
    }

    private final String name;
    private final String title;
    private final String description;
    private final List<Parameter> parameters;
    private final Work work;

    ReadTool(String name, String title, String description, List<Parameter> parameters, Work work) {
        this.name = name;
        this.title = title;
        this.description = description;
        this.parameters = parameters;
        this.work = work;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public JsonObject definition() {
        JsonObject properties = new JsonObject();
        JsonArray required = new JsonArray();
        for (Parameter p : parameters) {
            JsonObject type = new JsonObject();
            type.addProperty("type", p.number ? "integer" : "string");
            type.addProperty("description", p.description);
            if (p.number) {
                type.addProperty("minimum", p.min);
                type.addProperty("maximum", p.max);
            }
            properties.add(p.name, type);
            if (p.required) {
                required.add(p.name);
            }
        }
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "object");
        schema.add("properties", properties);
        if (!required.isEmpty()) {
            schema.add("required", required);
        }
        schema.addProperty("additionalProperties", false);

        JsonObject hints = new JsonObject();
        hints.addProperty("readOnlyHint", true);
        hints.addProperty("destructiveHint", false);
        hints.addProperty("idempotentHint", true);
        hints.addProperty("openWorldHint", false);

        JsonObject tool = new JsonObject();
        tool.addProperty("name", name);
        tool.addProperty("title", title);
        tool.addProperty("description", description);
        tool.add("inputSchema", schema);
        tool.add("annotations", hints);
        return tool;
    }

    @Override
    public JsonObject call(JsonObject arguments) {
        try {
            return result(work.run(check(arguments)), false);
        } catch (Problem e) {
            return result(e.getMessage(), true);
        }
    }

    private Arguments check(JsonObject given) throws Problem {
        for (String key : given.keySet()) {
            Parameter p = parameters.stream().filter(x -> x.name.equals(key)).findFirst().orElseThrow(
                    () -> new Problem(name + " has no argument \"" + key + "\". It takes: " + names()));
            JsonElement value = given.get(key);
            if (value.isJsonNull()) {
                continue;
            }
            if (!(value instanceof JsonPrimitive v) || v.isBoolean() || p.number != v.isNumber()) {
                throw new Problem(key + " has to be " + (p.number ? "a number" : "text"));
            }
            if (p.number && !(v.getAsDouble() >= p.min && v.getAsDouble() <= p.max)) {
                throw new Problem(String.format(Locale.ROOT, "%s has to be from %d to %d", key, p.min, p.max));
            }
        }
        Arguments checked = new Arguments(given);
        for (Parameter p : parameters) {
            if (p.required && checked.text(p.name) == null) {
                throw new Problem(name + " needs " + p.name + ": " + p.description);
            }
        }
        return checked;
    }

    private String names() {
        return parameters.isEmpty() ? "none" : String.join(", ", parameters.stream().map(Parameter::name).toList());
    }

    private static JsonObject result(String text, boolean error) {
        JsonObject block = new JsonObject();
        block.addProperty("type", "text");
        block.addProperty("text", text);
        JsonArray content = new JsonArray();
        content.add(block);
        JsonObject result = new JsonObject();
        result.add("content", content);
        result.addProperty("isError", error);
        return result;
    }
}
