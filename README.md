# GhidraKB

A collaborative Knowledge Base panel for Ghidra. Write markdown notes about
a binary, organize them into a page tree, link them straight to
addresses/functions/symbols/data types/bookmarks, tag them, and optionally
sync them to a folder of real markdown files (e.g. an Obsidian vault).

Pages live inside the Program itself, so they travel through Ghidra's
normal checkin/checkout flow -- no separate database to keep in sync.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/panel-dark.png">
  <img src="docs/images/panel.png" alt="The Knowledge Base panel beside the Listing and the Decompiler: a page about a firmware header, with the structure and the decompiled function in it">
</picture>

- **Pages that know the code**: links to functions, addresses and types follow
  renames, and the Listing and Decompiler show what has a page.
- **What the code looks like now**: decompiled functions and structures inside
  pages, always current.
- **Where you stand**: a dashboard with statuses, tasks and coverage, and
  suggestions for what to document next.
- **The big picture**: a graph of what's connected, and a map of subsystems.
- **Your notes, your files**: history for every page, sync with a folder of
  markdown, reports, and an API for scripts.
- **AI agents can read it and propose changes**, if you let them. You decide on each.

| Subsystem map | Knowledge graph |
|---|---|
| ![Three subsystems and the calls between them](docs/images/subsystems.png) | ![Pages, functions, types and subsystems with the links between them](docs/images/graph.png) |

## Status

GhidraKB is beta software: usable day-to-day, but keep backups of any
Program you care about before trying a new version. Page storage is
forward/backward-compatible and covered by unit tests, so upgrades aren't
expected to lose data -- but "beta" still means verify on a copy first.

| Ghidra (PUBLIC) | Java | Tested on |
|---|---|---|
| 12.2 | 25 | Linux, Windows, macOS |
| 12.1.4, 12.1.3, 12.0.4, 11.4.3 | 21 | Linux |

It's one build, tested on each of those; the zips differ only in the Ghidra
version on the label. What's new is in the [changelog](CHANGELOG.md),
and what's planned in the [roadmap](ROADMAP.md).

## Installing

Download the zip named for your Ghidra version from the
[Releases](https://github.com/NicholasSparks01/GhidraKB/releases) page,
install it via **File -> Install Extensions**, restart Ghidra, then enable
**Knowledge Base Plugin** under the CodeBrowser's **File -> Configure**.
Ghidra keeps extensions per version, so install it again after upgrading Ghidra.

The latest release is the one to use. Ones marked "Pre-release" are for trying out
what's coming: release candidates, and the development build that follows `main`.

On another update of one of those (12.0.2, say), take the nearest zip and choose
**Install Anyway** when Ghidra mentions the version. The panel's bottom right
corner shows which GhidraKB you have; hover it for the Ghidra version too.

## Building

```
export GHIDRA_INSTALL_DIR=/path/to/ghidra_install
./gradlew buildExtension
```

Install the resulting zip from `dist/` via **File -> Install Extensions**
(or unzip it into `<ghidra_install>/Extensions/Ghidra/`), then enable
**Knowledge Base Plugin** under the CodeBrowser's **File -> Configure**.

## Getting started

Opening a Program shows the **Knowledge Base** panel, docked on the right
by default. Click **New Page** in its toolbar to create your first page --
everything else below builds on that.

The panel follows Ghidra's theme (light or dark): the page list and the
**Mentioned here** and **Around this function** sections on the left, the
selected page on the right, and a
status bar showing the page count, sync folder and GhidraKB's version.

Press **F1** in the panel (or on any of its toolbar buttons) for the
built-in help, also listed under **Help -> Contents** as **Knowledge
Base**.

## Pages

- Pages form a tree. **New Page** in the toolbar adds a top-level page and
  **New Sub-Page** a child of the selected one; right-clicking a page (or
  empty space) and choosing **Create New Note** does the same.
- A new page can start from a template: **Function analysis**, **Data
  structure**, **Vulnerability finding** or **Investigation log**. Links
  to the function (and address) at the Listing/Decompiler cursor are
  filled in, and Function analysis suggests the function's name as the
  title. The last template used is remembered. You can add
  [your own](#templates).
- Drag a page onto another to nest it, or drop it between siblings to
  reorder.
- **Rename** and **Delete** act on the selected page. Deleting a page
  with sub-pages deletes them too, after a confirmation saying how many;
  one **Edit -> Undo** in the CodeBrowser brings them all back.
- Every page shows its place in the tree, its title, and who last edited
  it and when. Its [history](#page-history) has the versions before.

Toolbar actions have key bindings (when the panel has focus), all
rebindable under **Edit -> Tool Options -> Key Bindings**:

| Default | Action |
|---|---|
| Ctrl+Shift+D | Dashboard |
| Ctrl+Shift+G | Knowledge Graph |
| Ctrl+Shift+M | Subsystem Map |
| Ctrl+Shift+N | New Page |
| Ctrl+Alt+N | New Sub-Page |
| Ctrl+E | Edit the page / finish editing |
| F2 | Rename Page |
| Delete | Delete Page |
| F5 | Refresh |

## Templates

To make a template of your own, select a page and choose **Save as
Template** (right-click it, or use the panel's menu). It's then offered
whenever you create a page, and gives the new page its text, tags and
status. A template with a built-in one's name replaces that one.

**Show Templates** in the panel's menu lists them in a **Templates** folder
under your pages, to edit, delete or add to. These are filled in when a page
is made:

| Write | For |
|---|---|
| `{{title}}` | the new page's title |
| `{{date}}` | today's date |
| `{{function}}` | the function at the cursor: `[[function:{{function}}]]` |
| `{{address}}` | the cursor's address: `[[address:{{address}}]]` |
| `{{program}}`, `{{user}}` | the program's name, your user name |

Templates are stored in the Program and synced like pages, so everyone
working on it shares them. They stay out of search, the dashboard, the graph
and **Mentioned here**.

## Writing

Double-click a page (or press **Edit**) to start editing. Changes autosave
as you type; **Done**, or clicking away, commits and re-renders. While
editing, **Preview** shows the rendered page beside the editor, updating as
you type (the choice is remembered). The cross, **Discard edits**, stops
editing and puts the text back as it was.

Supported markdown:

| Write | For |
|---|---|
| `#` ... `######` | headings |
| `**bold**`, `*italic*`, `~~struck~~` | emphasis |
| `` `code` `` and ` ``` ` fences | code (taken literally) |
| `- item`, `1. item`, indented to nest | lists |
| `- [ ] todo`, `- [x] done` | task lists -- click a box to tick it |
| `\| a \| b \|` then `\|---\|--:\|` | tables (`:--`, `:-:`, `--:` align) |
| `[text](https://...)` | web links, opened in your browser |
| `> quote`, `---` | quotes (which can hold lists, code, ...), rules |
| `> [!warning] Title` then `> body` | callouts -- see below |
| ` ```mermaid ` fences | flowcharts and sequence diagrams -- see below |

Callouts use Obsidian's syntax, so they look the same in a synced vault:
`note`, `abstract`, `info`, `todo`, `tip`, `success`, `question`,
`warning`, `failure`, `danger`, `bug`, `example` and `quote`, with
Obsidian's aliases (`caution`, `error`, `faq`, `tldr`, ...). The title is
optional, and any other kind shows as a note titled with its name:

```markdown
> [!bug] Length is trusted
> `read_block` copies `hdr->len` bytes into a 256-byte buffer.
> - [ ] Check whether the bootloader validates it first
```

Mermaid **flowcharts** (`graph`/`flowchart`, any direction, the usual
node shapes, link styles and labels) and **sequence diagrams**
(participants, actors, messages, notes, `loop`/`alt`/`opt`/`par` and
other frames, `autonumber`) are drawn as diagrams in the theme's colors.
GhidraKB draws them itself, so nothing leaves your machine; styling
(`classDef`, `style`) and subgraph boxes are ignored, and other diagram
types show a note above their source. **Render Mermaid Diagrams** in Tool
Options turns this off.

```mermaid
sequenceDiagram
  participant H as Host
  participant D as Device
  H->>D: GET_STATUS
  alt locked
    D-->>H: 0x15 (NAK)
  else
    D-->>H: status block
  end
```

### Live embeds

An embed shows a piece of the program in the page itself. Write it on a line
of its own:

| Write | Shows |
|---|---|
| `![[decompile:FUN_00401000]]` | the function's C code |
| `![[disasm:FUN_00401000]]` | the function's instructions |
| `![[disasm:00401000]]` | 16 instructions from that address |
| `![[struct:/Boot/FwHeader]]` | the type's fields (or an enum's values) |

Inside a ` ``` ` block, an embed on its own line is replaced by its text, so
you can put your own comments around it. At most 200 lines are shown; add a
number to change that, as in `![[disasm:00401000|40]]`.

Only the embed itself is stored. What it shows is read from the program in
the background, with your Decompiler options, and follows the program as you
rename, retype and comment. Embeds count as links: they follow renames, show
when they're broken, and appear under **Mentioned here** and in the graph.
**Live Embeds** in Tool Options turns them into plain links. Markdown editors
such as Obsidian show an embed's text, not the code.

Type `[[` to write a link with completion: a list of link types comes up,
and once you've picked one (or typed e.g. `function:`) it lists that
type's targets from the program -- functions, labels, data types,
bookmark categories, pages, or for `address:` the cursor's address and
function entry points -- filtered as you type. Up/Down choose, Enter or
Tab accept (closing the link with `]]`), Escape closes the list, and
Ctrl+Space opens it anywhere.

Right-click in the editor for an **Insert Reference** menu (address,
function, bookmark, symbol, data type, or page, or an embed), which also
opens the completion list. Keyboard shortcuts:

| Default | Action |
|---|---|
| Ctrl/Cmd+B | Bold the selection |
| Ctrl/Cmd+I | Italicize the selection |
| Ctrl/Cmd+K | Open the Insert Reference menu |
| Ctrl+Space | Complete the link at the caret (or start one) |

The first three are rebindable via Ghidra's **Edit -> Tool Options -> Key
Bindings** (search "Knowledge Base"); the completion keys belong to the
editor.

## Page history

The clock beside **Edit** (or **Page History...** in the panel's menu or a
page's right-click menu) lists a page's earlier versions, with who wrote each
and when. Pick one to see what differs from the page now, or untick **Compare
with the page as it is now** to see what changed in that version. **Restore
This Version** gives the page its text and tags back; what it had until then
stays in the history, so you can always return.

There's one version per stretch of editing, not per autosave; several quick
changes in a row (tags, checkboxes, a rename) count as one too. Discarded edits
are kept as well. The last 20 versions of each page are stored in the Program
beside it: they're still there after closing Ghidra, and shared with everyone
working on it. When two people changed the same page, both texts are in its
history after the merge, whichever one was chosen.

## Links

Pages embed clickable links with `[[type:target|optional label]]`:

| Type | Jumps to |
|---|---|
| `address:00401000` | that address in the Listing |
| `function:FUN_00401000` | that function, by name or address |
| `symbol:some_name` | that symbol |
| `bookmark:CategoryName` | a bookmark in that category (asks if there's more than one) |
| `datatype:/Category/Path/Struct` | that type in the Data Type Manager |
| `page:Some Page Title` | another Knowledge Base page, by title or stable id |

Clicking a link navigates the binary (or, for `page:`, selects that page
in the tree). Every page shows a **Linked from** list of pages that link
to it. A link whose target isn't in the program (or Knowledge Base) is
shown struck through in red; hover it to see why.

Links follow renames. Rename a function, label, data type or data type
category in Ghidra and every link naming it is rewritten to the new name
(a separate undo step right after the rename's, so undoing a rename takes
two undos). Renaming a page rewrites `[[page:Old Title]]` links to it in
the same step. A link is only rewritten when nothing else still answers
to the old name.

Fastest way to add a link: right-click in the Listing or Decompiler and
open the **Knowledge Base** menu. It offers a link to each thing under the
cursor: the function (or the function an operand calls), the label, the
data type (of the data, struct field, variable or type name you're on) and
the address. The link goes into the selected page at the editor's caret.

## Margin icons

A small page icon marks every address and function that pages link to:

- in the **Listing**, in the marker margin on the left, beside any bookmark.
  A link to a function marks its first line only.
- in the **Decompiler**, in a narrow margin left of the line numbers: the line
  with the function's name for links to the function, and the line made from
  an address for links to that address. Only the main Decompiler window has
  it, not snapshots of it.

Hover for the pages' titles; double-click to open one. Links to a bookmark
category or a data type have no icon, since those can be all over the
program. **Margin Icons** in Tool Options turns them off.

## Mentioned here

The **Mentioned here** list under the page tree follows your cursor in the
Listing or Decompiler and shows every page whose links point at where you
are, best match first:

- **here** -- a link to the instruction, data or label under the cursor
- **this function** -- a link to the function you're in
- **data type here** -- a `datatype:` link to the type of the data under
  the cursor (or of the struct field you're on)
- **in this function** -- a link to some other spot inside the function

Click a page (or select it and press Enter) to open it. Hover for the
links that matched. New links in a page you're editing show up once you
leave the editor.

## Knowledge Discovery

Under it, **Around this function** shows what the Knowledge Base already
knows around the function at the cursor:

- its pages, or **Document it...** to start a Function analysis page
- the documented functions it calls, and that call it, with their pages
- the documented data types it uses (in its signature or variables)
- the functions it calls that have no page yet, each with **+ Page**

Calls through thunks count as calls to the real function; external
functions are left out. Click a function to go to it, a type to show it,
a page to open it. The dashboard's **Worth documenting next** comes from
the same analysis. Turn both off with **Knowledge Discovery** in Tool
Options.

## Knowledge Graph

**Knowledge Graph** in the toolbar (Ctrl+Shift+G) opens a window drawing how
everything the Knowledge Base mentions hangs together: pages, the functions,
data types, symbols, addresses and bookmarks they link to, and
[subsystems](#subsystem-map). Arrows show links and sub-pages, and what the
program itself says about those same items: which functions call each other,
which types they use, and which types contain others. Each kind has its own
shape and color, and better-connected items are larger.

- Drag to pan, use the wheel to zoom, drag an item to move it.
- Click an item to pick out its neighbors and list its connections beside the
  graph; double-click to open it. Right-click for more.
- **Focus on this** shows only what's within one, two or three steps of an
  item.
- **Show callers and callees** adds a function's callers and callees, though
  no page mentions them.
- The buttons along the top hide or show each kind; the box beside them finds
  items by name (Enter goes to the best match).

Opened with a page selected, it starts at that page. It keeps up with the
program and keeps its arrangement as things change.

## Subsystem Map

**Subsystem Map** (Ctrl+Shift+M, or the window's other tab) is for sorting a
program into the parts *you* see in it: firmware update, configuration,
network communication, a serial protocol. Each subsystem is a named, colored
box of functions and data types, and GhidraKB draws what they have to do with
each other: an arrow from one box to another counts the calls its functions
make there and the types of its that they use.

- **Add to it** from anywhere: right-click a function in the Listing,
  Decompiler or Functions window (or select several) and choose **Knowledge
  Base -> Add ... to Subsystem**; likewise a data type in the Listing or Data
  Type Manager. Or use **Add functions or types** on the map to search by name.
- Click a box for its members, what it uses and is used by, and functions
  that **may belong here** -- those tied most closely to its members.
- Click an arrow for the calls and types behind it.
- Drag a function or type to another box to move it there; drag a box by its
  title to arrange the map. **Arrange Automatically** starts over. Something
  can be in several subsystems (right-click it, **Also Add to...**).
- **Write a page about it** starts a page linking all its members. The bar
  under a box's name shows how many of its functions have a page.

Subsystems are stored in the Program like pages are, one entry each: they're
undone, checked in and merged the same way. Functions are remembered by their
place in the image, so renaming them or rebasing the program loses nothing,
and renamed data types are followed.

## Dashboard

With no page selected -- or after clicking **Dashboard** in the toolbar
(Ctrl+Shift+D) -- the panel shows an overview of the Knowledge Base:

- **Figures**: pages and links, how many pages are finished, open tasks,
  and coverage (how many of the program's functions have a page).
- **Status**: a bar split by status, with a count for each; click one to
  list its pages.
- **Tags**: each tag's page count and how many of those are finished,
  as a progress bar; click a tag to list its pages.
- **Tasks**: all `- [ ]` tasks together, and the pages with open ones.
- **Worth documenting next** (with Knowledge Discovery on): see below.
- **Recently edited** pages, and pages with **broken links**.

Coverage and suggestions walk the program's functions, so they're worked
out in the background and filled in a moment later.

## Statuses

Each page can have a status, shown as a solid pill before its tags and as
a colored dot on its icon in the page list. Click it to pick another. The
statuses on offer are set under **Edit -> Tool Options -> Knowledge Base
-> Page Statuses** (default: *Not started, In progress, Needs review,
Done*): list them in order, and end a name with `*` to count it as
finished -- otherwise the last one is. Search for `status:done` (or click
a status on the dashboard) to list the pages with it.

A status is stored as a nested tag, `status/in-progress`, so it needs no
format change: older versions of the plugin show it as an ordinary tag,
and in a synced Obsidian vault it appears under the `status` tag.

## Tags

Freeform tags (triage status, topic, whatever) show as chips under the
title, each in its own color (the same tag is always the same color).
Click **+ Tag** to add one or several (comma-separated); existing tags are
completed as you type. Click a tag to list every page with it; hover a
chip for an **x** to remove it.

## Search

The search box above the tree matches titles, body text, tags, and link
targets/labels as you type; `tag:name` (or `tag:"two words"`) keeps only
pages with that tag. The dropdown next to it restricts by link type. Matches are shown in full color, with ancestor context
grayed out.

## Syncing with a markdown folder

Click **Sync Folder** to mirror this Program's pages as real `.md` files
(e.g. into an Obsidian vault) -- one file per page, sub-pages in a sibling
folder named after their parent. Sync is two-way and automatic: edit in
Ghidra or in your markdown editor and the other side picks it up within
moments, including renames, moves, and tags (via frontmatter). Sync runs
in the background and compares content, not timestamps, so saving without
changing anything (or a clock that's off) never counts as an edit.
Deletions and importing unrelated existing notes always ask first. When a
page changed on both sides, a dialog shows what differs -- title, tags
and a line-by-line diff -- and lets you keep Ghidra's version, the file's,
or **both** (the file's becomes a new page beside the original). Hidden folders such as
`.obsidian`, `.git`, and `.trash` are ignored, so a note moved to
Obsidian's trash counts as deleted. Copying a note in your editor creates
a new page; the original keeps its identity.

Each file starts with a small frontmatter block:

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

Don't remove the `id` by hand -- it's what survives the file being renamed
or moved. Any other frontmatter you add (Obsidian properties such as
`aliases`) is kept as-is when Ghidra rewrites the file, though it lives only
in the file, not in the Program. The sync folder is a personal, local setting, so teammates can
each point the same shared Knowledge Base at their own vault (or not sync
at all).

## Exporting a report

**Export Report...** in the panel's menu writes pages to one markdown file
that can be read without Ghidra. Choose all pages or the selected one with its
sub-pages, and narrow that down by tag and status. A page that doesn't match
still appears as a heading if one under it does.

The file starts with a table of contents and follows the page tree. In it:

- links to functions, addresses, symbols and data types become names with
  their addresses or paths, and links between exported pages jump within the
  file;
- embeds are written out in full (up to 2,000 lines each);
- each bookmark category that's linked to gets a table of its bookmarks;
- a table at the end lists every address the pages refer to, with its label,
  its function and the pages.

Links that no longer lead anywhere are marked *(not found)*. Mermaid diagrams
stay as their source, which GitHub and Obsidian draw. Exporting doesn't change
the program.

## Collaboration

Pages live in the Program's Options, so they check in/out and merge like
everything else. Two people editing different pages never conflicts;
editing the *same* page shows up as a normal Ghidra merge conflict, and the
version that isn't chosen is still in the page's [history](#page-history). The
same goes for subsystems, except that they have no history.

If someone saves pages with a later GhidraKB in a way yours can't read, those
pages are left as they are, and the status bar says how many there are.

## Scripts

`kb.api.KnowledgeBase` gives Ghidra scripts the same Knowledge Base the panel
shows, in the CodeBrowser and headless:

```java
import kb.api.KnowledgeBase;
import kb.api.Page;

KnowledgeBase kb = KnowledgeBase.of(currentProgram);
Page page = kb.create("Boot", null, "Starts at " + kb.link(currentFunction) + ".");
kb.setStatus(page, "In progress");
for (Page p : kb.search("tag:crypto status:done")) {
    println(p.title());
}
```

It can read, search, write, move and delete pages, find those about a function,
address or data type, go through a page's history, fill subsystems, and write
the report. [KnowledgeBase.java](src/main/java/kb/api/KnowledgeBase.java) has
all of it. What a script does to a page is one version in its history.

Two scripts come with GhidraKB, under **Knowledge Base** in the Script Manager:

- **KnowledgeBaseFunctionPageScript** makes a page about the function at the
  cursor, with its code, callers and callees.
- **KnowledgeBaseExportScript** writes the report. Headless:

```
analyzeHeadless <project folder> <project> -process <program> -noanalysis -readOnly \
    -postScript KnowledgeBaseExportScript.java report.md
```

From 1.0 on, `kb.api` only gains things until 2.0. Anything outside it can
change in any release.

## AI agents

*New in 0.13; proposals in 0.14.* An AI agent such as Claude Code can use the Knowledge
Base as its memory of a binary, over [MCP](https://modelcontextprotocol.io): look up
what's known before it analyzes something, and propose what it found. It goes well beside an MCP server that
gives agents Ghidra's decompiler; this one has your notes.

It's off until you turn it on. In the panel's menu, open **AI Agent Access**, tick
the box, pick your agent, press **Copy**, and do what it says there: for Claude Code,
that's one command in a terminal. The panel's status bar says **Agents can read**
for as long as it's on.

| Tool | What the agent gets |
|---|---|
| `kb_overview` | Pages, statuses, tags, open tasks, coverage, what changed last |
| `kb_list_pages` | The page tree |
| `kb_search` | Pages by words, tag or status, with the lines that match |
| `kb_read_page` | A page, and what links to it |
| `kb_about` | What's known about a function, address, symbol or data type |
| `kb_subsystems` | Subsystems, their members, and how they depend on each other |
| `kb_suggest_next` | The functions most worth documenting next |

What to know before turning it on:

- **What an agent reads is sent to the AI service it uses.** It can read the pages
  of every program open in a CodeBrowser, so leave this off while one is open whose
  notes have to stay with you.
- **Nothing an agent does changes a page.** It can only propose changes, and only if you
  allow that as well.
- **Only from this computer, and only with the token.** **New Token** shuts out
  everyone who has the old one. Keep it out of files you share.
- **Asked lately** in the same window lists what agents asked.

### Proposals

Tick **Let them propose changes** as well, and agents can suggest new pages, edits, tags,
statuses and subsystem members. Each one waits until you accept, edit or reject it.

![The Agent Proposals window: an edit of a page with the reason, where to look, and the lines that change, above Accept, Edit and Reject](docs/images/proposals.png)

| Tool | What the agent does |
|---|---|
| `kb_propose_page` | Suggests a new page |
| `kb_propose_edit` | Suggests changes to a page's text, tags or status |
| `kb_propose_subsystem` | Suggests a subsystem, or members for one |
| `kb_proposals` | Sees what came of its proposals, and why |
| `kb_withdraw` | Takes one back |

- The status bar says **3 to review**. Click it to decide.
- You see the exact text that would change, why, and where to look. What you accept is what
  you saw: if the page has changed since, you're shown that first.
- Accepting is one undo step, signed with both names (`ann via claude-code`), and has its
  own version in the page's history.
- Proposals stay on your computer. Your team sees what you've accepted, once you check it in.
- A shared program has to be checked out.

### Good to know

There's one server for all of Ghidra's windows. If two Ghidras run at once, the
second can't have the same port: only the first is read. From 1.0 on, the tools and
their arguments stay as they are until 2.0; how the answers are worded can change.

## Development

Thin Ghidra glue over plain controllers/services:

- `KnowledgeBasePlugin` / `KnowledgeBaseProvider` -- plugin + docking panel
- `PageController` / `TreeController` / `EditorController` -- UI orchestration
- `PageService` / `SyncService` -- business logic
- `kb.api` -- what scripts can use
- `kb.mcp` -- what AI agents can: the protocol (`McpProtocol`), the server
  (`McpServer`), the tools (`KbTools`, `ProposeTools`), and turning it on (`AgentAccess`)
- `kb.proposals` -- what agents proposed: keeping it (`Proposals`) and what accepting it
  would do (`Outcome`); `ProposalsProvider` is the window to decide in
- `kb.storage` -- persistence (`KbPageStore`, `KbPageCodec`, `PageHistory`)
- `kb.sync` -- markdown-folder sync
- `kb.mentions` -- the "Mentioned here" reverse index (`MentionIndex`, and
  `MentionIndexBuilder`, which resolves links against the Program), kept
  current in the background by `MentionWatcher`; `MarginIcons` shows it in
  the Listing's and Decompiler's margins
- `kb.embed` -- live embeds: reading them from the program (`EmbedReader`) and
  keeping what's on show up to date (`EmbedLibrary`)
- `kb.export` -- exported reports: which pages (`ReportPages`) and how they're
  written (`MarkdownReport`)
- `kb.links` -- link maintenance and authoring: rename following
  (`RenameEvents`, `LinkRewriter`), `[[` completion (`LinkCompletion`,
  `LinkSuggestions`) and Add Reference candidates (`ReferenceCandidates`)
- `kb.model` -- plain data (`KbPage`, `KbReference`, `PageLinks`) and page
  templates (`PageTemplates`, `UserTemplates`)
- `GraphProvider` -- the graph window, with a controller per tab
  (`KnowledgeGraphController`, `SubsystemMapController`)
- `kb.graph` -- the Knowledge Graph's data (`KnowledgeGraphBuilder`) and layout
- `kb.subsystem` -- subsystems: storage, and what links them (`SubsystemAnalysis`)
- `kb.ui.graph` -- drawing both

```
export GHIDRA_INSTALL_DIR=/path/to/ghidra_install
./gradlew test
```

CI builds once, against the oldest supported Ghidra, then tests, installs and
uses that build in all of them, and in the newest one on Windows and macOS too.
[CONTRIBUTING.md](CONTRIBUTING.md) has the other tests, and how releases are made.

## License

Apache License 2.0 -- see [LICENSE](LICENSE).

GhidraKB is an independent project. It isn't affiliated with or endorsed by the
National Security Agency, which develops [Ghidra](https://github.com/NationalSecurityAgency/ghidra).
