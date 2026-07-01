# GhidraKB

A collaborative Knowledge Base panel for Ghidra. Write freeform markdown
notes about a binary, organize them into a page hierarchy, link them
straight to addresses/functions/symbols/data types/bookmarks, tag them by
triage status, and optionally keep them synced to a folder of real
markdown files so you can edit in Obsidian (or any markdown editor) too.

Pages live inside the Program itself, so they travel through Ghidra's
normal checkin/checkout flow along with everything else in a shared
project -- there's no separate database to keep in sync with the binary.

## Note
GhidraKB is at a very early beta stage. Upgrading to a newer GhidraKB may corrupt the Project you are working on.
Use at your own risk.

## Building It

```
export GHIDRA_INSTALL_DIR=/path/to/ghidra_install
./gradlew buildExtension
```

This produces a zip under `dist/`. Install it from Ghidra via
**File -> Install Extensions**, or unzip it directly into
`<ghidra_install>/Extensions/Ghidra/`. Then enable **Knowledge Base
Plugin** in the CodeBrowser's **File -> Configure** plugin list.

## Getting started

Opening a Program shows the **Knowledge Base** panel (defaults to docked
on the right). Click **New Page** to create the first page -- this is the
only step needed; everything else below builds on a page that already
exists.

## Page organization

- Pages form a tree (left side of the panel). **New Page** creates a
  top-level page; **New Sub-Page** creates a child of whichever page is
  selected.
- **Drag and drop** a page onto another to make it a child of that page
  (appended at the end), or drop it *between* two existing children to
  reorder/reparent it to that exact position.
- **Rename Page** renames the selected page in place.
- **Delete Page** removes the selected page. A page with sub-pages can't
  be deleted until its children are moved or deleted first.

## Writing pages

Click **Edit Page** to open the markdown editor, **Save Page** to render
it back. The renderer supports a deliberately small subset of markdown
(no external dependency was worth pulling into a single-jar extension):

- `#`, `##`, `###` headings
- `**bold**`, `*italic*`, `` `inline code` ``
- fenced ` ``` ` code blocks
- `- item` / `* item` bullet lists, `1. item` numbered lists
- `> quote` blockquotes
- `---` horizontal rules
- blank-line-separated paragraphs

## Linking into the binary ("kb-links")

Pages can embed clickable links that jump straight to something in the
Program, using `[[type:target|optional label]]` syntax:

| Syntax | Resolves to |
|---|---|
| `[[address:00401000\|label]]` | Jumps to that address in the Listing |
| `[[bookmark:CategoryName\|label]]` | Jumps to a bookmark in that category. If the category has multiple bookmarks, you're prompted to pick which one |
| `[[function:FUN_00401000\|label]]` | Jumps to that function (by name or address) |
| `[[symbol:some_name\|label]]` | Jumps to that symbol |
| `[[datatype:/Category/Path/StructName\|label]]` | Opens that data type in the Data Type Manager |

The `\|label` part is optional; without it, the link displays as
`type: target`. Clicking a kb-link in the rendered page view navigates
Ghidra directly.

The fastest way to add an address link: right-click anywhere in the
Listing or Decompiler and choose **Knowledge Base -> Add Reference Here**.
It inserts a `[[address:...]]` link for your current cursor location into
whichever page you're currently editing (opening the editor for the
selected page first, if it isn't already open).

## Tags

Each page can carry freeform tags (e.g. a triage status like
"Untriaged" / "In-Progress" / "Complete", or anything else you want).
They show as colored chips under the page title:

- Click the **+** chip to type a new tag (or several at once,
  comma-separated) and press Enter.
- Hover over a chip to reveal an **x** and remove that tag.
- Tags can't contain commas -- that's the delimiter for typing several at once.

## Search and filtering

The box above the page tree filters live as you type, matching page
titles, body text, and kb-link targets/labels (including tags). The
dropdown next to it additionally restricts the list to pages that have at
least one reference of a given type (e.g. show only pages that mention a
bookmark). Matched pages are shown in full color; pages shown only as
ancestor context for a deeper match are grayed out.

## Attribution

Every page shows who last edited it and when, just under the breadcrumb.
Renaming, editing, and tag changes all update this.

## Syncing with a markdown folder (e.g. Obsidian)

Click **Sync Folder** to point this Program's Knowledge Base at a folder
on disk. Once configured:

- Every page becomes one `.md` file in that folder. A page's sub-pages
  live in a sibling folder matching its own filename (minus `.md`) --
  e.g. `Networking.md` and `Networking/TCP.md` are siblings, matching
  Obsidian's "folder note" convention.
- Edits sync **both ways, automatically** -- no manual sync button.
  Saving/renaming/tagging/moving a page in Ghidra writes the file
  immediately; editing, renaming, or moving a file in your markdown
  editor is picked up within about half a second of the file changing on
  disk, no need to touch Ghidra.
- Rearranging the synced folder (renaming files, dragging them into
  different subfolders, creating brand-new `.md` files) is reflected back
  as page renames/reparenting/creation in Ghidra.
- Tags round-trip through Obsidian-native frontmatter (`tags: [a, b]`),
  so Obsidian's own tag search/pane picks them up.
- If a page changes in Ghidra *and* its file changes externally before
  either side is synced, you'll be asked which version to keep -- this
  never happens silently.
- If a synced file disappears (e.g. deleted in Finder/Obsidian), you'll
  be asked to confirm before the page is deleted from the Knowledge Base.
- The first time you point sync at a folder that already has unrelated
  notes in it, you'll get one confirmation before they're imported as new
  pages.

Each synced file starts with a small frontmatter block:

```
---
id: 3f9e2a1b-44cd-4b21-9876-1234567890ab
tags: [Untriaged, networking]
created: 2026-06-20T14:32:00Z
modified: 2026-06-21T09:15:00Z
modifiedBy: alice
---
Page content here, including [[address:00401000|entry]] kb-links.
```

The `id` is what makes a page's identity survive being renamed or moved
on disk -- don't remove it by hand. `[[type:target|label]]` kb-link
syntax happens to look like an Obsidian wikilink, so Obsidian will render
it with "unresolved link" styling; that's cosmetic only and doesn't
affect anything in Ghidra.

The sync folder is a personal setting (stored locally, not in the shared
Program), so different teammates can point the same shared Knowledge Base
at different local vaults -- or not sync at all -- independently.

## Collaboration notes

Knowledge Base pages live in the Program's Options, so they check in,
check out, and merge along with everything else. A page that's edited
differently by two people at once shows up as one normal Ghidra merge
conflict (pick mine/theirs/original) -- editing two different pages never
conflicts with each other, regardless of who touched what.
