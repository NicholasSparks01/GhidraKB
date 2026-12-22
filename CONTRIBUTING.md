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

If you change any of these, please add or update a test. Logic that needs a
`Program` can have one: `kb.TestProgram` is a small real one, in memory. The
panel and windows themselves aren't covered; try those changes by hand in
Ghidra and describe what you did in the PR.

## Coding conventions

- Match the surrounding style: 4-space indent, and explain *why* in comments
  rather than restating *what* the code does.
- Keep the Ghidra-facing classes thin; put real logic in the
  controllers/services/model so it stays testable.
- New source files get the Apache 2.0 header (copy it from any existing
  `.java` file).

## Pull requests

- Keep PRs focused on one change.
- Make sure `./gradlew test` passes and `./gradlew buildExtension` succeeds.
- Note which Ghidra version you built and tested against.

## Releases

Releases are automatic. Every push to `main` that passes CI and changes
something that ships becomes a GitHub Release: the commit is tagged
`vMAJOR.MINOR.PATCH`, with a zip for each supported Ghidra version attached.

There is one build. It's compiled against the oldest supported Ghidra, and the
tests run on that jar with each version in `.github/ghidra-versions.json` (and
the JDK it needs). The zips are copies that differ in one line,
`version=` in `extension.properties`, since Ghidra warns about an extension
whose version isn't its own. So don't use anything the oldest one lacks: it
won't compile in CI. To run the tests on a jar yourself, as CI does:

```
./gradlew test -PkbJar=/path/to/GhidraKB.jar
```

When a new Ghidra comes out, run the **Add a Ghidra version** workflow. It tests
the latest release's build on it and, with *publish* ticked, adds a zip labelled
for it to that release. Then add the version to `.github/ghidra-versions.json`.

Pushes that only
touch docs or CI (`*.md`, `LICENSE`, `.github/`, `.gitattributes`,
`.gitignore`) don't release; their commits appear in the next release's
notes.

Each release bumps the patch number. Put `#minor` or `#major` in a commit
message to bump that part instead, or `[skip release]` in the last commit
of a push to hold the release back. To preview what the next release would
be, run `.github/scripts/plan-release.sh` locally.

By contributing, you agree that your contributions are licensed under the
project's [Apache License 2.0](LICENSE).
