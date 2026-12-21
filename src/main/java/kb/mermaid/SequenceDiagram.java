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
 * A Mermaid sequence diagram: participants (and actors), messages, notes,
 * and loop/alt/opt/par/critical/break/rect frames with their else/and
 * sections. activate/deactivate and links are accepted and ignored.
 */
public final class SequenceDiagram {

    public record Participant(String id, String label, boolean actor) {
    }

    /** Message line style and head. */
    public enum Head {
        NONE, ARROW, CROSS, OPEN
    }

    /** One row of the diagram, in order. */
    public sealed interface Step permits Message, Note, FrameStart, FrameSection, FrameEnd {
    }

    public record Message(String from, String to, String text, boolean dotted, Head head, int number)
            implements Step {
    }

    public enum NotePlace {
        LEFT, RIGHT, OVER
    }

    public record Note(NotePlace place, String first, String second, String text) implements Step {
    }

    public record FrameStart(String kind, String label) implements Step {
    }

    public record FrameSection(String label) implements Step {
    }

    public record FrameEnd() implements Step {
    }

    private final Map<String, Participant> participants = new LinkedHashMap<>();
    private final List<Step> steps = new ArrayList<>();

    public List<Participant> participants() {
        return List.copyOf(participants.values());
    }

    public List<Step> steps() {
        return List.copyOf(steps);
    }

    private static final Pattern PARTICIPANT =
            Pattern.compile("^(participant|actor)\\s+(.+?)(?:\\s+as\\s+(.+))?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern MESSAGE = Pattern.compile(
            "^([^\\s:+-][^:]*?)\\s*(-->>|->>|-->|->|--x|-x|--\\)|-\\))\\s*[+-]?\\s*([^:]+?)\\s*(?::\\s*(.*))?$");
    private static final Pattern NOTE = Pattern.compile(
            "^note\\s+(left of|right of|over)\\s+([^,:]+?)\\s*(?:,\\s*([^:]+?))?\\s*:\\s*(.*)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern FRAME =
            Pattern.compile("^(loop|alt|opt|par|critical|break|rect)\\b\\s*(.*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SECTION = Pattern.compile("^(else|and|option)\\b\\s*(.*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern IGNORED = Pattern.compile(
            "^(activate|deactivate|link|links|properties|details|title|accTitle|accDescr|box)\\b.*",
            Pattern.CASE_INSENSITIVE);

    public static boolean isSequence(String header) {
        return header.trim().equalsIgnoreCase("sequenceDiagram");
    }

    public static SequenceDiagram parse(String source) throws MermaidException {
        String[] lines = source.split("\\R");
        int i = 0;
        while (i < lines.length && strip(lines[i]).isEmpty()) {
            i++;
        }
        if (i == lines.length || !isSequence(strip(lines[i]))) {
            throw new MermaidException("A sequence diagram starts with \"sequenceDiagram\".");
        }
        SequenceDiagram d = new SequenceDiagram();
        boolean autonumber = false;
        int number = 0;
        int depth = 0;
        for (i++; i < lines.length; i++) {
            String s = strip(lines[i]);
            if (s.isEmpty() || IGNORED.matcher(s).matches()) {
                continue;
            }
            if (s.equalsIgnoreCase("autonumber") || s.toLowerCase().startsWith("autonumber ")) {
                autonumber = true;
                continue;
            }
            Matcher m;
            if ((m = PARTICIPANT.matcher(s)).matches()) {
                String id = m.group(2).trim();
                String label = m.group(3) != null ? m.group(3).trim() : id;
                d.participants.put(id, new Participant(id, Flowchart.unquote(label),
                        m.group(1).equalsIgnoreCase("actor")));
            } else if ((m = NOTE.matcher(s)).matches()) {
                String place = m.group(1).toLowerCase();
                String first = d.use(m.group(2).trim());
                String second = m.group(3) == null ? null : d.use(m.group(3).trim());
                d.steps.add(new Note(place.startsWith("left") ? NotePlace.LEFT
                        : place.startsWith("right") ? NotePlace.RIGHT : NotePlace.OVER,
                        first, second, Flowchart.unquote(m.group(4).trim())));
            } else if ((m = FRAME.matcher(s)).matches()) {
                depth++;
                d.steps.add(new FrameStart(m.group(1).toLowerCase(), m.group(2).trim()));
            } else if ((m = SECTION.matcher(s)).matches()) {
                if (depth == 0) {
                    throw new MermaidException("Line " + (i + 1) + ": \"" + m.group(1) + "\" outside a frame.");
                }
                d.steps.add(new FrameSection(m.group(2).trim()));
            } else if (s.equalsIgnoreCase("end")) {
                if (depth == 0) {
                    throw new MermaidException("Line " + (i + 1) + ": \"end\" without a loop/alt/opt to close.");
                }
                depth--;
                d.steps.add(new FrameEnd());
            } else if ((m = MESSAGE.matcher(s)).matches()) {
                String arrow = m.group(2);
                Head head = arrow.endsWith(">>") ? Head.ARROW
                        : arrow.endsWith("x") ? Head.CROSS
                        : arrow.endsWith(")") ? Head.OPEN : Head.NONE;
                String from = d.use(m.group(1).trim());
                String to = d.use(m.group(3).trim());
                String text = m.group(4) == null ? "" : Flowchart.unquote(m.group(4).trim());
                d.steps.add(new Message(from, to, text, arrow.startsWith("--"), head, autonumber ? ++number : 0));
            } else {
                throw new MermaidException("Line " + (i + 1) + ": can't read \"" + s + "\".");
            }
        }
        while (depth-- > 0) {
            d.steps.add(new FrameEnd()); // be forgiving about a missing "end"
        }
        if (d.participants.isEmpty()) {
            throw new MermaidException("This sequence diagram has no participants.");
        }
        return d;
    }

    private String use(String id) {
        participants.putIfAbsent(id, new Participant(id, id, false));
        return id;
    }

    private static String strip(String line) {
        int c = line.indexOf("%%");
        return (c < 0 ? line : line.substring(0, c)).trim();
    }
}
