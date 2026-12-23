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
import kb.proposals.Proposal;

import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/** A tool that takes a few simple arguments and answers with text. */
final class TextTool implements McpProtocol.Tool {

    private enum Type {
        TEXT("text"), NUMBER("a number"), LIST("a list of texts"), EDITS("a list of objects with \"find\" and \"replace\"");

        final String words;

        Type(String words) {
            this.words = words;
        }
    }

    /** One of a tool's arguments. {@code min} and {@code max} are for numbers. */
    record Parameter(String name, Type type, boolean required, String description, int min, int max) {

        static Parameter text(String name, String description) {
            return new Parameter(name, Type.TEXT, false, description, 0, 0);
        }

        static Parameter needed(String name, String description) {
            return new Parameter(name, Type.TEXT, true, description, 0, 0);
        }

        static Parameter number(String name, String description, int min, int max) {
            return new Parameter(name, Type.NUMBER, false, description, min, max);
        }

        static Parameter list(String name, String description) {
            return new Parameter(name, Type.LIST, false, description, 0, 0);
        }

        static Parameter edits(String name, String description) {
            return new Parameter(name, Type.EDITS, false, description, 0, 0);
        }

        private JsonObject schema() {
            JsonObject schema = of(switch (type) {
                case TEXT -> "string";
                case NUMBER -> "integer";
                case LIST, EDITS -> "array";
            });
            schema.addProperty("description", description);
            if (type == Type.NUMBER) {
                schema.addProperty("minimum", min);
                schema.addProperty("maximum", max);
            } else if (type == Type.LIST) {
                schema.add("items", of("string"));
            } else if (type == Type.EDITS) {
                JsonObject properties = new JsonObject();
                properties.add("find", of("string"));
                properties.add("replace", of("string"));
                schema.add("items", object(properties, List.of("find", "replace")));
            }
            return schema;
        }

        private boolean takes(JsonElement value) {
            return switch (type) {
                case TEXT -> isText(value);
                case NUMBER -> value instanceof JsonPrimitive v && v.isNumber();
                case LIST -> value instanceof JsonArray a && all(a, Parameter::isText);
                case EDITS -> value instanceof JsonArray a && all(a, e -> e instanceof JsonObject o && o.size() == 2
                        && isText(o.get("find")) && isText(o.get("replace")));
            };
        }

        private static boolean all(JsonArray a, Predicate<JsonElement> what) {
            return elements(a).allMatch(what);
        }

        private static boolean isText(JsonElement e) {
            return e instanceof JsonPrimitive p && p.isString();
        }

        private static JsonObject of(String type) {
            JsonObject o = new JsonObject();
            o.addProperty("type", type);
            return o;
        }
    }

    /** (Ghidra 11.4's Gson has no asList().) */
    private static Stream<JsonElement> elements(JsonArray a) {
        return StreamSupport.stream(a.spliterator(), false);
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
        /** What the agent calls itself. */
        final String client;

        private Arguments(JsonObject given, String client) {
            this.given = given;
            this.client = client;
        }

        /** Just as it was given, spaces and all; "" if it wasn't. */
        String raw(String name) {
            JsonElement e = given.get(name);
            return e == null || e.isJsonNull() ? "" : e.getAsString();
        }

        /** Without empty ones; empty if it isn't given. */
        List<String> list(String name) {
            return array(name).map(e -> e.getAsString().trim()).filter(t -> !t.isEmpty()).distinct().toList();
        }

        List<Proposal.Edit> edits(String name) {
            return array(name).map(JsonElement::getAsJsonObject).map(o -> new Proposal.Edit(
                    o.get("find").getAsString(), o.get("replace").getAsString())).toList();
        }

        private Stream<JsonElement> array(String name) {
            return given.get(name) instanceof JsonArray a ? elements(a) : Stream.empty();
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
    private final boolean reads;
    private final BooleanSupplier offered;

    /** One that only reads. */
    TextTool(String name, String title, String description, List<Parameter> parameters, Work work) {
        this(name, title, description, parameters, work, true, () -> true);
    }

    TextTool(String name, String title, String description, List<Parameter> parameters, Work work, boolean reads,
            BooleanSupplier offered) {
        this.name = name;
        this.title = title;
        this.description = description;
        this.parameters = parameters;
        this.work = work;
        this.reads = reads;
        this.offered = offered;
    }

    @Override
    public boolean isOffered() {
        return offered.getAsBoolean();
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public JsonObject definition() {
        JsonObject properties = new JsonObject();
        parameters.forEach(p -> properties.add(p.name, p.schema()));
        JsonObject schema = object(properties, parameters.stream().filter(Parameter::required).map(Parameter::name)
                .toList());

        JsonObject hints = new JsonObject();
        hints.addProperty("readOnlyHint", reads);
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

    private static JsonObject object(JsonObject properties, List<String> needed) {
        JsonObject schema = Parameter.of("object");
        schema.add("properties", properties);
        if (!needed.isEmpty()) {
            JsonArray required = new JsonArray();
            needed.forEach(required::add);
            schema.add("required", required);
        }
        schema.addProperty("additionalProperties", false);
        return schema;
    }

    @Override
    public JsonObject call(JsonObject arguments, String client) {
        try {
            return result(work.run(check(arguments, client)), false);
        } catch (Problem e) {
            return result(e.getMessage(), true);
        }
    }

    private Arguments check(JsonObject given, String client) throws Problem {
        for (String key : given.keySet()) {
            Parameter p = parameters.stream().filter(x -> x.name.equals(key)).findFirst().orElseThrow(
                    () -> new Problem(name + " has no argument \"" + key + "\". It takes: " + names()));
            JsonElement value = given.get(key);
            if (value.isJsonNull()) {
                continue;
            }
            if (!p.takes(value)) {
                throw new Problem(key + " has to be " + p.type.words);
            }
            if (p.type == Type.NUMBER && !(value.getAsDouble() >= p.min && value.getAsDouble() <= p.max)) {
                throw new Problem(String.format(Locale.ROOT, "%s has to be from %d to %d", key, p.min, p.max));
            }
        }
        Arguments checked = new Arguments(given, client);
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
