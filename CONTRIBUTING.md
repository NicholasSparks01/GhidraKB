# Contributing to GhidraKB

Thanks for your interest in improving GhidraKB! This is a small Ghidra
extension, so the process is lightweight.

## Building

You need a local Ghidra install and a JDK matching the one Ghidra targets
(Java 21 for Ghidra 12.1.x).

```
export GHIDRA_INSTALL_DIR=/path/to/ghidra_install
./gradlew buildExtension
```

The extension `.zip` lands in `dist/`. Install it via Ghidra's
**File → Install Extensions**, then enable **Knowledge Base Plugin** in the
CodeBrowser's **File → Configure** list.

## Running tests

```
./gradlew test
```

The suite covers the logic -- above all the parts where a subtle bug would
silently corrupt or drop a user's notes:

- `kb.storage.KbPageCodec` -- the on-disk page wire format (round-trip,
  legacy formats, control-char safety)
- `kb.storage.PageHistory` -- what makes a version, undo, restoring, and pages
  from a later format
- `kb.api.KnowledgeBase` -- what scripts can use
- `kb.mcp` -- the server for AI agents: the protocol, who gets in, what the tools
  answer, and that none of them changes the program
- `kb.proposals` -- what agents proposed: whether it still fits, and that accepting
  it never loses someone else's change
- `kb.sync.MarkdownFrontmatter` -- parsing/rendering synced-file frontmatter
- `kb.sync.SyncPaths` -- which files in the sync folder count as pages
  (hidden folders like `.trash` are skipped)
- `kb.sync.MarkdownSyncEngine` -- the whole sync against a temp folder, with
  in-memory `PageRepository` / `SyncState` (pushes, pulls, conflicts, renames,
  moves, deletes, copies, content-hash change detection)
- `kb.sync.DuplicateIds` -- which file keeps a page's id when a note was
  copied outside Ghidra
- `kb.mentions.MentionIndex` -- which pages the "Mentioned here" panel lists
  for a cursor location, and in what order
- `kb.links.LinkRewriter` -- rewriting link targets after a rename
- `kb.ui.PageQuery` -- parsing the tree's search box (`tag:` terms)
- `kb.model.TaskLists` -- ticking `- [ ]` task items
- `kb.model.PageTemplates` -- new-page templates
- `kb.model.PageStatus` -- statuses as `status/` tags, and the configurable workflow
- `kb.dashboard.DashboardStats` -- the dashboard's page figures
- `kb.discovery.Discovery` -- ranking what to document next; `KnowledgeMap`
- `kb.mermaid` -- parsing Mermaid flowcharts and sequence diagrams, layout, drawing
- `kb.ui.DiscoveryRenderer` -- the "Around this function" section's HTML
- `kb.sync.LineDiff` -- the sync conflict dialog's line diff
- `kb.sync.ScaleTest` -- 1,000 linked pages: refresh work and sync passes stay fast
- `kb.PageService.subtree` -- what a recursive delete takes, children first
- `kb.links.LinkCompletion` -- what `[[` completion offers at the caret, its
  ranking, and the edit accepting a suggestion makes
- `kb.ui.MarkdownRenderer` -- markdown-to-HTML, including HTML escaping
- `kb.model.PageLinks` -- cross-page link resolution and backlinks
- `kb.graph` -- the Knowledge Graph: building it, narrowing it, laying it out
- `kb.subsystem` -- storing subsystems (undo, rename, rebase), the links
  between them, and placing them on the map

- `kb.LinkageTest` -- everything the compiled classes use exists in the Ghidra
  the tests run on, including what only a dialog uses

- `kb.CompatibilityTest` -- what [has to stay compatible](#what-has-to-stay-compatible)
- `kb.UpgradeTest` -- programs saved by older releases open with everything in
  them, and survive being edited by this version

If you change any of these, please add or update a test. Logic that needs a
`Program` can have one: `kb.TestProgram` is a small real one, in memory.

The panel, its dialogs and the margin icons are tested in a real CodeBrowser,
and shared projects with two users on a real Ghidra Server (`src/uiTest`):

```
./gradlew uiTest                            # everything; opens windows for a minute
./gradlew uiTest -PuiTests=PanelUiTest      # one class
```

The README's pictures come from there too: `./gradlew uiTest -PuiTests=Screenshots`
draws them again, into `docs/images`. The originals of the project's art are in
`docs/art`; `kb.ui.KbArt` shows it.

They use a settings folder of their own, not yours. Leave the mouse and keyboard
alone while they run: taking the focus away can fail them.

To install a finished zip in Ghidra and use it, again without touching your own
settings:

```
python3 .github/scripts/install-check/install-check.py dist/<zip> dev
```

To try an AI agent, or another MCP client, on the server without Ghidra's windows:

```
./gradlew mcpTestServer -PmcpPort=8418 -PmcpToken=kb_for_testing_only
```

CI runs MCP's own conformance tests on it, and MCP Inspector
(`.github/scripts/mcp-check/mcp-check.sh`, which downloads both).

## How the code is organized

Thin Ghidra glue over plain controllers and services:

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

## Coding conventions

- Match the surrounding style: 4-space indent, and explain *why* in comments
  rather than restating *what* the code does.
- Keep the Ghidra-facing classes thin; put real logic in the
  controllers/services/model so it stays testable.
- New source files get the Apache 2.0 header (copy it from any existing
  `.java` file).

## What has to stay compatible

`kb.CompatibilityTest` and `kb.proposals.ProposalFormatTest` compare all of this with
what's recorded in `src/test/resources/compatibility`. If one fails because you added
something, update the record; if it's because something changed or went away, change the
code back.

- **What's stored in programs.** Older releases have to keep reading what new
  ones write. `kb.storage.StorageFormat` says how to add something without
  breaking that, and what to do when it can't be avoided.
- **`kb.api`.** Scripts use it: add to it, but don't change or remove what's
  there. The scripts in `ghidra_scripts` are compiled by Ghidra when they run, so
  the build doesn't check them; the install check does.
- **Links and embeds** in a page's text, and the **files of a synced folder**: people's
  notes are full of them.
- **The tools for AI agents** (`kb.mcp.KbTools`, `ProposeTools`): their names and arguments. How the
  answers are worded can change. None of them changes the program, and that's tested:
  what an agent proposes takes effect only when a person accepts it in Ghidra. Don't
  add a tool that accepts.

## Pull requests

- Keep PRs focused on one change.
- Make sure `./gradlew test` passes and `./gradlew buildExtension` succeeds.
- `main` only takes pull requests whose **All checks** passed: the built zip is
  tested, installed and used in every supported Ghidra on Linux, and in the
  newest one on Windows and macOS. (If GitHub has no Mac to run it on, a pull
  request can go ahead; a release can't.)
- A new or updated dependency needs its checksum recorded:
  `./gradlew --write-verification-metadata sha256 help testClasses`.

## Releases

There is one build. It's compiled against the oldest supported Ghidra, and the
tests run on that jar with each version in `.github/ghidra-versions.json` (and
the JDK it needs). The zips are copies that differ in one line,
`version=` in `extension.properties`, since Ghidra warns about an extension
whose version isn't its own. So don't use anything the oldest one lacks: it
won't compile in CI. To run the tests on a jar yourself, as CI does:

```
./gradlew test uiTest -PkbJar=/path/to/GhidraKB.jar
```

**Development build.** Each merge to `main` that changes more than documents
replaces the files of the
[`dev` pre-release](https://github.com/NicholasSparks01/GhidraKB/releases/tag/dev).
The panel shows the commit it was built from.

**Releasing** is two runs of the **Release** workflow:

1. From `main`: publishes a candidate, `vX.Y.Z-rc.1`, as a pre-release. Its notes
   have a [short checklist](.github/release-checklist.md): go through it in your
   own Ghidra. If something's wrong, fix it and make another candidate.
2. From that candidate's tag, with *checklist* ticked: builds the same commit as
   `vX.Y.Z` and makes it the latest release.

Before a candidate, add what's new to [CHANGELOG.md](CHANGELOG.md).

The next version bumps the patch number, or the minor or major one if a commit
since the last release has `#minor` or `#major` in its message; or enter one
yourself. To preview it, run `.github/scripts/plan-release.sh candidate`.

Each release has a `SHA256SUMS` file and a signed record of the workflow run that
built it, which `gh attestation verify <zip> --repo NicholasSparks01/GhidraKB`
checks.

After a release that changes what's stored in a program, run the **Upgrade
samples** workflow for it on a branch. It saves a test program with that release's
own code, which `UpgradeTest` opens from then on.

When a new Ghidra comes out, run the **Add a Ghidra version** workflow. It tests
the latest release's build on it and, with *publish* ticked, adds a zip labelled
for it to that release. Then add the version, with its download's SHA-256, to
`.github/ghidra-versions.json`.

By contributing, you agree that your contributions are licensed under the
project's [Apache License 2.0](LICENSE).
