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
package kb;

import ghidra.app.decompiler.DecompilerMarginService;
import ghidra.app.services.MarkerDescriptor;
import ghidra.app.services.MarkerService;
import ghidra.app.services.MarkerSet;
import ghidra.app.util.viewer.listingpanel.MarkerClickedListener;
import ghidra.framework.plugintool.PluginTool;
import ghidra.framework.plugintool.util.ServiceListener;
import ghidra.program.model.address.SingleAddressSetCollection;
import ghidra.program.model.listing.Program;
import ghidra.program.util.MarkerLocation;
import ghidra.util.Msg;
import kb.mentions.MentionIndex;
import kb.mentions.MentionIndex.Mark;
import kb.model.KbPage;
import kb.ui.DecompilerMargin;
import kb.ui.KbIcons;
import kb.ui.KbTheme;
import kb.ui.MarginTip;

import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import java.awt.Component;
import java.awt.Graphics2D;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.PointerInfo;
import java.awt.Window;
import java.awt.image.BaseMultiResolutionImage;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.function.Consumer;

/**
 * Small page icons beside the addresses and functions that pages link to: in
 * the Listing through Ghidra's own marker margin (shared with bookmarks), in
 * the Decompiler in a narrow margin of its own. Hovering names the pages, a
 * double-click opens one.
 *
 * Both Ghidra services are optional and can come and go with their plugins.
 */
final class MarginIcons implements ServiceListener {

    private static final String NAME = "Knowledge Base";

    private final PluginTool tool;
    private final Consumer<KbPage> open;
    private boolean enabled;

    private Program program;
    private MentionIndex index;

    private MarkerService markers;
    private MarkerSet markerSet;
    private Program markedProgram;
    private MarkerClickedListener clickListener;

    private DecompilerMarginService decompiler;
    private DecompilerMargin decompilerMargin;

    private ImageIcon badge;
    private boolean badgeDark;

    MarginIcons(PluginTool tool, Consumer<KbPage> open) {
        this.tool = tool;
        this.open = open;
        tool.addServiceListener(this);
    }

    boolean isEnabled() {
        return enabled;
    }

    void setEnabled(boolean on) {
        if (on == enabled) {
            return;
        }
        enabled = on;
        if (on) {
            attachMarkers(tool.getService(MarkerService.class));
            attachDecompiler(tool.getService(DecompilerMarginService.class));
        } else {
            detachMarkers();
            detachDecompiler();
        }
    }

    /** Shows this index's marks (null: none). */
    void show(Program newProgram, MentionIndex newIndex) {
        program = newProgram;
        index = newIndex;
        updateMarkers();
        if (decompilerMargin != null) {
            decompilerMargin.show(program, index);
        }
    }

    void dispose() {
        tool.removeServiceListener(this);
        setEnabled(false);
        program = null;
        index = null;
    }

    @Override
    public void serviceAdded(Class<?> type, Object service) {
        if (enabled && type == MarkerService.class && markers == null) {
            attachMarkers((MarkerService) service);
        } else if (enabled && type == DecompilerMarginService.class && decompiler == null) {
            attachDecompiler((DecompilerMarginService) service);
        }
    }

    @Override
    public void serviceRemoved(Class<?> type, Object service) {
        if (service == markers) {
            detachMarkers();
        } else if (service == decompiler) {
            detachDecompiler();
        }
    }

    // ----------------------------------------------------------------
    // Listing
    // ----------------------------------------------------------------

    private void attachMarkers(MarkerService service) {
        if (service == null) {
            return;
        }
        markers = service;
        try {
            MarkerClickedListener listener = this::markerDoubleClicked;
            service.setMarkerClickedListener(listener);
            clickListener = listener;
        } catch (IllegalStateException e) {
            // Ghidra has room for one listener, and another extension got
            // there first: the icons still show, but don't open anything.
            Msg.debug(this, "Knowledge Base icons in the Listing won't open pages", e);
        }
        updateMarkers();
    }

    private void detachMarkers() {
        if (markers == null) {
            return;
        }
        removeMarkerSet();
        if (clickListener != null) {
            markers.setMarkerClickedListener(null);
            clickListener = null;
        }
        markers = null;
    }

    private void removeMarkerSet() {
        if (markerSet != null) {
            markers.removeMarker(markerSet, markedProgram);
            markerSet = null;
            markedProgram = null;
        }
    }

    private void updateMarkers() {
        if (markers == null) {
            return;
        }
        if (program != markedProgram) {
            removeMarkerSet();
        }
        if (program == null || index == null) {
            return;
        }
        if (markerSet == null) {
            // Above bookmarks: it's small enough to leave theirs visible.
            markerSet = markers.createPointMarker(NAME, "Places that Knowledge Base pages link to", program,
                    MarkerService.BOOKMARK_PRIORITY + 1, true, false, false, KbTheme.accent(), badge());
            markerSet.setMarkerDescriptor(new MarkerDescriptor() {
                @Override
                public String getTooltip(MarkerLocation loc) {
                    List<Mark> here = marksAt(loc);
                    return here.isEmpty() ? null : MarginTip.lines(here);
                }

                @Override
                public ImageIcon getIcon(MarkerLocation loc) {
                    return badge();
                }
            });
            markedProgram = program;
        }
        markerSet.setAddressSetCollection(new SingleAddressSetCollection(index.markedAddresses()));
    }

    private List<Mark> marksAt(MarkerLocation loc) {
        return index == null || loc == null || loc.getProgram() != program || loc.getAddr() == null ? List.of()
                : index.marksAt(loc.getAddr());
    }

    private void markerDoubleClicked(MarkerLocation loc) {
        open(marksAt(loc));
    }

    /** The badge as an image, which is what Ghidra's margin draws; sharp on
     *  scaled displays too, and in the current theme's colors. */
    private ImageIcon badge() {
        if (badge == null || badgeDark != KbTheme.isDark()) {
            badgeDark = KbTheme.isDark();
            badge = new ImageIcon(new BaseMultiResolutionImage(draw(KbIcons.MARGIN_BADGE, 1),
                    draw(KbIcons.MARGIN_BADGE, 2), draw(KbIcons.MARGIN_BADGE, 3)));
        }
        return badge;
    }

    private static BufferedImage draw(Icon icon, int scale) {
        BufferedImage image = new BufferedImage(icon.getIconWidth() * scale, icon.getIconHeight() * scale,
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.scale(scale, scale);
        icon.paintIcon(null, g, 0, 0);
        g.dispose();
        return image;
    }

    // ----------------------------------------------------------------
    // Decompiler
    // ----------------------------------------------------------------

    private void attachDecompiler(DecompilerMarginService service) {
        if (service == null || service.getDecompilerPanel() == null) {
            return;
        }
        decompiler = service;
        decompilerMargin = new DecompilerMargin(service.getDecompilerPanel(), this::open);
        decompilerMargin.show(program, index);
        service.addMarginProvider(decompilerMargin);
    }

    private void detachDecompiler() {
        if (decompiler != null) {
            decompiler.removeMarginProvider(decompilerMargin);
            decompilerMargin.dispose();
            decompilerMargin = null;
            decompiler = null;
        }
    }

    // ----------------------------------------------------------------

    /** Opens the page, or asks which one if there are several. */
    private void open(List<Mark> marks) {
        if (marks.size() == 1) {
            open.accept(marks.get(0).page());
        } else if (!marks.isEmpty()) {
            JPopupMenu menu = new JPopupMenu();
            for (Mark m : marks) {
                JMenuItem item = new JMenuItem(m.page().getTitle(), KbIcons.PAGE);
                item.addActionListener(e -> open.accept(m.page()));
                menu.add(item);
            }
            PointerInfo pointer = MouseInfo.getPointerInfo();
            Component over = windowUnder(pointer);
            if (over == null) {
                open.accept(marks.get(0).page());
                return;
            }
            Point at = pointer.getLocation();
            Point origin = over.getLocationOnScreen();
            menu.show(over, at.x - origin.x, at.y - origin.y);
        }
    }

    /** The Ghidra window under the pointer (the Listing and Decompiler can
     *  each be in one of their own). */
    private static Component windowUnder(PointerInfo pointer) {
        if (pointer == null) {
            return null;
        }
        Window active = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
        if (active != null && active.isShowing() && active.getBounds().contains(pointer.getLocation())) {
            return active;
        }
        for (Window w : Window.getWindows()) {
            if (w.isShowing() && w.getBounds().contains(pointer.getLocation())) {
                return w;
            }
        }
        return null;
    }
}
