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
package kb.mermaid;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A Mermaid flowchart ({@code graph TD} / {@code flowchart LR}): nodes with
 * shapes and labels, and edges (solid, dotted or thick; with or without an
 * arrow; optionally labelled). Styling statements (classDef, style, click,
 * ...) are accepted and ignored; subgraph boundaries are ignored but their
 * contents are kept.
 */
public final class Flowchart {

    public enum Direction {
        TD, BT, LR, RL
    }

    public enum Shape {
        RECT, ROUND, STADIUM, SUBROUTINE, CYLINDER, CIRCLE, DIAMOND, HEXAGON, ASYMMETRIC, PARALLELOGRAM
    }

    public enum Line {
        SOLID, DOTTED, THICK
    }

    public record Node(String id, String label, Shape shape) {
    }

    public record Edge(String from, String to, String label, Line line, boolean arrow) {
    }

    private final Direction direction;
    private final Map<String, Node> nodes = new LinkedHashMap<>();
    private final List<Edge> edges = new ArrayList<>();

    private Flowchart(Direction direction) {
        this.direction = direction;
    }

    public Direction direction() {
        return direction;
    }

    public List<Node> nodes() {
        return List.copyOf(nodes.values());
    }

    public List<Edge> edges() {
        return List.copyOf(edges);
    }

    public Node node(String id) {
        return nodes.get(id);
    }

    private static final Pattern HEADER =
            Pattern.compile("^(?:graph|flowchart)(?:\\s+(TD|TB|BT|LR|RL))?\\s*;?\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern IGNORED = Pattern.compile(
            "^(classDef|class|style|linkStyle|click|direction|end|accTitle|accDescr)\\b.*", Pattern.CASE_INSENSITIVE);
    private static final Pattern SUBGRAPH = Pattern.compile("^subgraph\\b.*", Pattern.CASE_INSENSITIVE);
    private static final Pattern ID = Pattern.compile("[\\p{L}\\p{N}_](?:[\\p{L}\\p{N}_$]|[.-](?![-.=>]))*");
    // "-- text -->", "-. text .->", "== text ==>"
    private static final Pattern TEXT_LINK = Pattern.compile(
            "\\s*(--|-\\.|==)\\s+([^\\s>|-][^>]*?)\\s*(-->|---|\\.->|\\.-|==>|===)\\s*");
    // "-->", "---", "-.->", "==>", "--x", "--o", "~~~", with an optional |label|
    private static final Pattern LINK = Pattern.compile(
            "\\s*<?(-{2,}|-\\.+-|={2,}|~~~)(>|x|o)?\\s*(?:\\|([^|]*)\\|)?\\s*");

    public static boolean isFlowchart(String header) {
        return HEADER.matcher(header.trim()).matches();
    }

    public static Flowchart parse(String source) throws MermaidException {
        List<String> statements = new ArrayList<>();
        for (String raw : source.split("\\R")) {
            String line = stripComment(raw).trim();
            for (String part : line.split(";")) {
                if (!part.isBlank()) {
                    statements.add(part.trim());
                }
            }
        }
        if (statements.isEmpty() || !isFlowchart(statements.get(0))) {
            throw new MermaidException("A flowchart starts with \"graph TD\" or \"flowchart LR\".");
        }
        Matcher h = HEADER.matcher(statements.get(0));
        h.matches();
        String dir = h.group(1) == null ? "TD" : h.group(1).toUpperCase();
        Flowchart chart = new Flowchart(dir.equals("TB") ? Direction.TD : Direction.valueOf(dir));
        for (int i = 1; i < statements.size(); i++) {
            String s = statements.get(i);
            if (IGNORED.matcher(s).matches() || SUBGRAPH.matcher(s).matches()) {
                continue;
            }
            chart.parseStatement(s, i + 1);
        }
        if (chart.nodes.isEmpty()) {
            throw new MermaidException("This flowchart has no nodes.");
        }
        return chart;
    }

    private static String stripComment(String line) {
        int c = line.indexOf("%%");
        return c < 0 ? line : line.substring(0, c);
    }

    /** node-group (link node-group)* where a group is "a & b". */
    private void parseStatement(String s, int lineNo) throws MermaidException {
        int[] pos = { 0 };
        List<String> left = parseGroup(s, pos, lineNo);
        while (pos[0] < s.length()) {
            String rest = s.substring(pos[0]);
            String label = null;
            Line line;
            boolean arrow;
            Matcher t = TEXT_LINK.matcher(rest);
            Matcher l = LINK.matcher(rest);
            if (t.lookingAt()) {
                label = t.group(2).trim();
                String end = t.group(3);
                line = t.group(1).startsWith("=") ? Line.THICK : t.group(1).equals("-.") ? Line.DOTTED : Line.SOLID;
                arrow = end.endsWith(">");
                pos[0] += t.end();
            } else if (l.lookingAt()) {
                String body = l.group(1);
                line = body.startsWith("=") ? Line.THICK : body.contains(".") ? Line.DOTTED : Line.SOLID;
                arrow = l.group(2) != null && !body.equals("~~~");
                label = l.group(3) == null ? null : l.group(3).trim();
                pos[0] += l.end();
            } else {
                throw new MermaidException("Line " + lineNo + ": expected a link (-->) at \"" + rest.trim() + "\".");
            }
            List<String> right = parseGroup(s, pos, lineNo);
            for (String a : left) {
                for (String b : right) {
                    edges.add(new Edge(a, b, label == null || label.isEmpty() ? null : unquote(label), line, arrow));
                }
            }
            left = right;
        }
    }

    private List<String> parseGroup(String s, int[] pos, int lineNo) throws MermaidException {
        List<String> ids = new ArrayList<>();
        while (true) {
            skipSpaces(s, pos);
            ids.add(parseNode(s, pos, lineNo));
            skipSpaces(s, pos);
            if (pos[0] < s.length() && s.charAt(pos[0]) == '&') {
                pos[0]++;
                continue;
            }
            return ids;
        }
    }

    private static final String[][] SHAPES = {
        { "([", "])", "STADIUM" }, { "[[", "]]", "SUBROUTINE" }, { "[(", ")]", "CYLINDER" },
        { "((", "))", "CIRCLE" }, { "{{", "}}", "HEXAGON" }, { "[/", "/]", "PARALLELOGRAM" },
        { "[\\", "\\]", "PARALLELOGRAM" }, { "[/", "\\]", "PARALLELOGRAM" }, { "[\\", "/]", "PARALLELOGRAM" },
        { "[", "]", "RECT" }, { "(", ")", "ROUND" }, { "{", "}", "DIAMOND" }, { ">", "]", "ASYMMETRIC" },
    };

    private String parseNode(String s, int[] pos, int lineNo) throws MermaidException {
        Matcher m = ID.matcher(s);
        m.region(pos[0], s.length());
        if (!m.lookingAt()) {
            throw new MermaidException("Line " + lineNo + ": expected a node id at \"" + s.substring(pos[0]).trim() + "\".");
        }
        String id = m.group();
        // An id can't end in '-' or '.' when a link follows ("A-->B").
        while (id.length() > 1 && (id.endsWith("-") || id.endsWith("."))) {
            id = id.substring(0, id.length() - 1);
        }
        pos[0] = m.start() + id.length();
        for (String[] shape : SHAPES) {
            if (s.startsWith(shape[0], pos[0])) {
                int textStart = pos[0] + shape[0].length();
                int close;
                if (textStart < s.length() && s.charAt(textStart) == '"') {
                    int q = s.indexOf('"', textStart + 1);
                    close = q < 0 ? -1 : s.indexOf(shape[1], q + 1);
                } else {
                    close = s.indexOf(shape[1], textStart);
                }
                if (close < 0) {
                    throw new MermaidException("Line " + lineNo + ": node \"" + id + "\" is missing its closing \""
                            + shape[1] + "\".");
                }
                String label = unquote(s.substring(textStart, close).trim());
                pos[0] = close + shape[1].length();
                nodes.put(id, new Node(id, label, Shape.valueOf(shape[2])));
                return id;
            }
        }
        nodes.putIfAbsent(id, new Node(id, id, Shape.RECT));
        return id;
    }

    private static void skipSpaces(String s, int[] pos) {
        while (pos[0] < s.length() && Character.isWhitespace(s.charAt(pos[0]))) {
            pos[0]++;
        }
    }

    static String unquote(String s) {
        String t = s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"") ? s.substring(1, s.length() - 1) : s;
        return t.replace("<br>", "\n").replace("<br/>", "\n").replace("<br />", "\n")
                .replace("&quot;", "\"").replace("#quot;", "\"");
    }
}
