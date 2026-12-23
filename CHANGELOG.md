# Changelog

What each version brought. Every version is on the
[releases page](https://github.com/NicholasSparks01/GhidraKB/releases), with its
full list of changes.

## 0.15 (2026-12-23)

- **GhidraKB has a face**: a burning book on the panel, and the dragon that guards it.
- **A place to start**: for a program without pages, the panel offers to write about
  the function at the cursor, write the first page, use a folder of markdown files or
  connect an AI agent.
- **About GhidraKB**, in the panel's menu or by clicking the version at the bottom right:
  what's new, where to report a problem, and the versions to mention there.
- What scripts, agents, synced folders and other people's programs rely on is checked
  with every change, so that it stays as it is from 1.0 on.
- The README is shorter; everything in detail is in the new [guide](docs/guide.md).

## 0.14 (2026-12-23)

- **AI agents can propose changes**: new pages, edits, tags, statuses and subsystem
  members. Each waits in **Agent Proposals** until you accept, edit or reject it, and
  nothing changes before that. Off until you tick **Let them propose changes** under
  **AI Agent Access**, also if agents could read already.
- Comparisons of versions wrap long lines, and spell out characters that can't be seen.

## 0.13 (2026-12-23)

- **AI agents can read the Knowledge Base**, over MCP: search and read pages, ask
  what's known about a function, address or data type, go through subsystems, and
  see what to document next. Off until you turn it on under **AI Agent Access**,
  for programs on this computer that have the token, and read-only.
- An open page follows when you switch Ghidra between light and dark.
- **Around this function** lists calls in the same order each time.

## 0.12 (2026-12-23)

- **Page history**: the last 20 versions of each page, to compare and restore.
- **Discard** edits instead of keeping them.
- **Scripting**: `kb.api.KnowledgeBase` for Ghidra scripts and headless use, and
  two scripts that use it.
- Pages saved by a later version in a way this one can't read are left alone.

## 0.11 (2026-12-22)

- Every release is installed and used in every supported Ghidra, on Linux, Windows
  and macOS, before it's published. Releases have checksums and signed build records.
- A page with deeply nested quotes no longer freezes the panel.

## 0.10 (2026-12-22)

- One build for Ghidra 11.4.3 to 12.2. The panel shows GhidraKB's version.

## 0.6 to 0.9 (2026-12-22)

- **Export Report** (0.9): pages as one markdown file.
- **Margin icons** (0.8) in the Listing and the Decompiler.
- **Live embeds** (0.7): decompiled code, disassembly and structures inside pages.
- **Your own templates** (0.6) for new pages.

## 0.5 (2026-12-21)

- **Knowledge Graph** and **Subsystem Map**.

## 0.4 (2026-12-21)

- **Dashboard**, page statuses, callouts, Mermaid diagrams, and **Knowledge
  Discovery**: what's around the current function, and what to document next.
- Syncing runs in the background, and shows both sides of a conflict.

## 0.3 (2026-12-21)

- A new look that follows Ghidra's theme, tables and task lists, templates, F1 help.

## 0.2 (2026-12-21)

- **Mentioned here**, links that follow renames, and `[[` completion.

## 0.1 (2026-12-21)

- The first release: pages in the program, linked to its code, and syncing with a
  folder of markdown files.
