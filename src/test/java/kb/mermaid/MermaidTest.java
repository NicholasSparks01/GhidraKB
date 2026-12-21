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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import kb.mermaid.Flowchart.Edge;
import kb.mermaid.Flowchart.Line;
import kb.mermaid.Flowchart.Shape;
import org.junit.Test;

import java.awt.Color;
import java.awt.Font;
import java.awt.geom.Rectangle2D;
import java.util.List;

/** Parsing, laying out and drawing Mermaid diagrams. */
public class MermaidTest {

    private static final MermaidRenderer.Palette PALETTE = new MermaidRenderer.Palette(Color.WHITE, Color.BLACK,
            Color.GRAY, Color.DARK_GRAY, Color.LIGHT_GRAY, Color.BLUE, Color.YELLOW, Color.ORANGE, Color.GRAY);
    private static final Font FONT = new Font(Font.SANS_SERIF, Font.PLAIN, 12);

    // ---------------------------------------------------------------- flowcharts

    @Test
    public void flowchartNodesShapesAndChains() throws MermaidException {
        Flowchart f = Flowchart.parse("""
                graph LR
                  %% a comment
                  A[Load image] --> B{Magic ok?} -->|yes| C(Decrypt)
                  B -- no --> D((Fail))
                  C & D --> E[["Done"]]
                  classDef x fill:#f00
                  style A fill:#0f0
                """);
        assertEquals(Flowchart.Direction.LR, f.direction());
        assertEquals(List.of("A", "B", "C", "D", "E"), f.nodes().stream().map(Flowchart.Node::id).toList());
        assertEquals(Shape.DIAMOND, f.node("B").shape());
        assertEquals("Magic ok?", f.node("B").label());
        assertEquals(Shape.ROUND, f.node("C").shape());
        assertEquals(Shape.CIRCLE, f.node("D").shape());
        assertEquals(Shape.SUBROUTINE, f.node("E").shape());
        assertEquals("Done", f.node("E").label());
        assertEquals(List.of(
                new Edge("A", "B", null, Line.SOLID, true),
                new Edge("B", "C", "yes", Line.SOLID, true),
                new Edge("B", "D", "no", Line.SOLID, true),
                new Edge("C", "E", null, Line.SOLID, true),
                new Edge("D", "E", null, Line.SOLID, true)), f.edges());
    }

    @Test
    public void linkStylesWithoutSpaces() throws MermaidException {
        Flowchart f = Flowchart.parse("flowchart TB\nA-->B\nB---C\nC-.->D\nD==>E\nE-. maybe .->A\nE~~~F");
        assertEquals(Flowchart.Direction.TD, f.direction());
        List<Edge> e = f.edges();
        assertEquals(new Edge("A", "B", null, Line.SOLID, true), e.get(0));
        assertEquals(new Edge("B", "C", null, Line.SOLID, false), e.get(1));
        assertEquals(new Edge("C", "D", null, Line.DOTTED, true), e.get(2));
        assertEquals(new Edge("D", "E", null, Line.THICK, true), e.get(3));
        assertEquals(new Edge("E", "A", "maybe", Line.DOTTED, true), e.get(4));
        assertFalse(e.get(5).arrow());
    }

    @Test
    public void semicolonsSubgraphsAndQuotedLabels() throws MermaidException {
        Flowchart f = Flowchart.parse("graph TD;\nsubgraph boot [Boot]\nA[\"read (hdr)\"] --> B;\nend\nB --> C[a<br>b]");
        assertEquals("read (hdr)", f.node("A").label());
        assertEquals("a\nb", f.node("C").label());
        assertEquals(2, f.edges().size());
    }

    @Test
    public void flowchartErrorsSayWhere() {
        expectError("graph TD\nA --> ", "Line 2");
        expectError("graph TD\nA[unclosed --> B", "closing");
        expectError("graph TD\n%% only a comment", "no nodes");
    }

    @Test
    public void layoutRanksFollowEdgesAndCyclesStillWork() throws MermaidException {
        Flowchart f = Flowchart.parse("graph TD\nA --> B --> C --> A\nA --> D\nD --> C");
        FlowchartPainter painter = new FlowchartPainter(f, PALETTE, FONT);
        int a = painter.indexOf("A");
        int b = painter.indexOf("B");
        int c = painter.indexOf("C");
        assertTrue(painter.rank[b] > painter.rank[a]);
        assertTrue(painter.rank[c] > painter.rank[b]);
        // Same-rank nodes don't overlap.
        Rectangle2D rb = painter.boxes[b];
        Rectangle2D rd = painter.boxes[painter.indexOf("D")];
        assertEquals(painter.rank[b], painter.rank[painter.indexOf("D")]);
        assertFalse(rb.intersects(rd));
        // Lower ranks are lower down (TD).
        assertTrue(painter.boxes[c].getY() > painter.boxes[b].getMaxY());
    }

    @Test
    public void leftToRightAndBottomToTop() throws MermaidException {
        FlowchartPainter lr = new FlowchartPainter(Flowchart.parse("graph LR\nA --> B"), PALETTE, FONT);
        assertTrue(lr.boxes[1].getX() > lr.boxes[0].getMaxX());
        FlowchartPainter bt = new FlowchartPainter(Flowchart.parse("graph BT\nA --> B"), PALETTE, FONT);
        assertTrue(bt.boxes[1].getMaxY() < bt.boxes[0].getY());
    }

    // ---------------------------------------------------------------- sequence diagrams

    @Test
    public void sequenceParticipantsMessagesNotesAndFrames() throws MermaidException {
        SequenceDiagram d = SequenceDiagram.parse("""
                sequenceDiagram
                  autonumber
                  participant H as Host
                  actor U
                  H->>+D: GET_STATUS
                  D-->>-H: status
                  loop every 10 ms
                    H-)D: poll
                  else timeout
                    H-xD: reset
                  end
                  Note over H,D: handshake done
                  Note right of D: idle
                  D->D: self check
                """);
        assertEquals(List.of("H", "U", "D"), d.participants().stream().map(SequenceDiagram.Participant::id).toList());
        assertEquals("Host", d.participants().get(0).label());
        assertTrue(d.participants().get(1).actor());
        List<SequenceDiagram.Step> s = d.steps();
        SequenceDiagram.Message first = (SequenceDiagram.Message) s.get(0);
        assertEquals(new SequenceDiagram.Message("H", "D", "GET_STATUS", false, SequenceDiagram.Head.ARROW, 1), first);
        SequenceDiagram.Message reply = (SequenceDiagram.Message) s.get(1);
        assertTrue(reply.dotted());
        assertEquals(new SequenceDiagram.FrameStart("loop", "every 10 ms"), s.get(2));
        assertEquals(SequenceDiagram.Head.OPEN, ((SequenceDiagram.Message) s.get(3)).head());
        assertEquals(new SequenceDiagram.FrameSection("timeout"), s.get(4));
        assertEquals(SequenceDiagram.Head.CROSS, ((SequenceDiagram.Message) s.get(5)).head());
        assertTrue(s.get(6) instanceof SequenceDiagram.FrameEnd);
        assertEquals(new SequenceDiagram.Note(SequenceDiagram.NotePlace.OVER, "H", "D", "handshake done"), s.get(7));
        SequenceDiagram.Note right = (SequenceDiagram.Note) s.get(8);
        assertEquals(SequenceDiagram.NotePlace.RIGHT, right.place());
        assertNull(right.second());
        assertEquals("D", ((SequenceDiagram.Message) s.get(9)).to());
    }

    @Test
    public void sequenceErrorsAndForgivenessAboutEnd() throws MermaidException {
        expectError("sequenceDiagram\nA->>B: hi\nend", "end");
        expectError("sequenceDiagram\nwhat is this", "Line 2");
        SequenceDiagram d = SequenceDiagram.parse("sequenceDiagram\nopt maybe\nA->>B: x");
        assertTrue(d.steps().get(d.steps().size() - 1) instanceof SequenceDiagram.FrameEnd);
    }

    @Test
    public void wideMessagesPushColumnsApart() throws MermaidException {
        SequencePainter narrow = new SequencePainter(SequenceDiagram.parse("sequenceDiagram\nA->>B: x"), PALETTE, FONT);
        SequencePainter wide = new SequencePainter(SequenceDiagram.parse(
                "sequenceDiagram\nA->>B: a much longer message that needs a lot of room"), PALETTE, FONT);
        assertTrue(wide.centers[1] - wide.centers[0] > narrow.centers[1] - narrow.centers[0] + 100);
    }

    // ---------------------------------------------------------------- rendering

    @Test
    public void rendersAtTheRequestedScale() throws MermaidException {
        MermaidRenderer.Diagram one = MermaidRenderer.render("graph TD\nA-->B", PALETTE, FONT, 1);
        MermaidRenderer.Diagram two = MermaidRenderer.render("graph TD\nA-->B", PALETTE, FONT, 2);
        assertEquals(one.width(), two.width());
        assertTrue(two.image().getWidth() >= 2 * one.width() - 1);
        assertTrue(MermaidRenderer.render("sequenceDiagram\nA->>B: hi", PALETTE, FONT, 1).height() > 50);
    }

    @Test
    public void otherDiagramTypesAreNamedInTheError() {
        try {
            MermaidRenderer.render("%% x\npie title Pets\n\"Dogs\" : 3", PALETTE, FONT, 1);
            fail();
        } catch (MermaidException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("\"pie\""));
        }
    }

    private static void expectError(String source, String fragment) {
        try {
            MermaidRenderer.render(source, PALETTE, FONT, 1);
            fail("expected an error for: " + source);
        } catch (MermaidException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(fragment));
        }
    }
}
