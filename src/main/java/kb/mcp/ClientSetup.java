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

/** How to tell each agent where the server is. */
public enum ClientSetup {

    CLAUDE_CODE("Claude Code", "Run this in a terminal:") {
        @Override
        public String text(String url, String token) {
            return "claude mcp add --transport http --scope user ghidrakb " + url
                    + " --header \"Authorization: Bearer " + token + "\"";
        }
    },
    VS_CODE("VS Code (Copilot)", "Add this to mcp-config.json in the .copilot folder of your user folder:") {
        @Override
        public String text(String url, String token) {
            return json(url, token, ",\n      \"tools\": [\"*\"]");
        }
    },
    CODEX("Codex", "Add this to config.toml in the .codex folder of your user folder:") {
        @Override
        public String text(String url, String token) {
            return "[mcp_servers.ghidrakb]\nurl = \"" + url + "\"\nhttp_headers = { \"Authorization\" = \"Bearer " + token
                    + "\" }\n";
        }
    },
    OTHER("Another agent", "Most take this. Keep it out of files you share: it has the token in it.") {
        @Override
        public String text(String url, String token) {
            return json(url, token, "");
        }
    };

    private final String label;
    private final String how;

    ClientSetup(String label, String how) {
        this.label = label;
        this.how = how;
    }

    public String how() {
        return how;
    }

    public abstract String text(String url, String token);

    private static String json(String url, String token, String more) {
        return "{\n  \"mcpServers\": {\n    \"ghidrakb\": {\n      \"type\": \"http\",\n      \"url\": \"" + url
                + "\",\n      \"headers\": { \"Authorization\": \"Bearer " + token + "\" }" + more
                + "\n    }\n  }\n}\n";
    }

    @Override
    public String toString() {
        return label;
    }
}
