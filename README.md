<p align="center">
  <img src="docs/images/logo.png" width="240" alt="A red dragon curled around a burning book">
</p>

<h1 align="center">GhidraKB</h1>

<p align="center">
  A Knowledge Base for what you're reversing, inside Ghidra.<br>
  <a href="https://github.com/NicholasSparks01/GhidraKB/releases/latest">Download</a> ·
  <a href="#getting-started">Getting started</a> ·
  <a href="docs/guide.md">Guide</a> ·
  <a href="CHANGELOG.md">What's new</a>
</p>

Write markdown notes about a binary and link them straight to its functions, addresses
and data types. They're kept inside the program itself, so they're saved with it and
shared the way your team shares the rest of its analysis: through a Ghidra Server.
There's no separate database.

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
  markdown such as an Obsidian vault, reports, and an API for scripts.
- **AI agents can read it and propose changes**, if you let them. You decide on each.

| Subsystem map | Knowledge graph |
|---|---|
| ![Three subsystems and the calls between them](docs/images/subsystems.png) | ![Pages, functions, types and subsystems with the links between them](docs/images/graph.png) |

## Installing

1. Download the zip named for your Ghidra version from the
   [latest release](https://github.com/NicholasSparks01/GhidraKB/releases/latest).
2. In Ghidra's project window, choose **File → Install Extensions**, add the zip,
   and restart Ghidra.
3. In the CodeBrowser, tick **Knowledge Base Plugin** under **File → Configure**.

| Ghidra (PUBLIC) | Java | Tested on |
|---|---|---|
| 12.2 | 25 | Linux, Windows, macOS |
| 12.1.4, 12.1.3, 12.0.4, 11.4.3 | 21 | Linux |

On another update of one of those (12.0.2, say), take the nearest zip and choose
**Install Anyway** when Ghidra mentions the version. Ghidra keeps extensions per
version, so install it again after upgrading Ghidra.

GhidraKB is beta software. It's usable day to day, and new versions are tested on
programs saved by older ones, but keep a backup of any program you care about before
you upgrade.

## Getting started

Open a program. The **Knowledge Base** panel is on the right, and offers ways to start:

![The panel for a program without pages: write about the function at the cursor, write the first page, use a folder of markdown files, or connect an AI agent](docs/images/welcome.png)

1. **Write about a function.** Put the cursor in one and choose **Write about** it. The
   page comes with headings to fill in.
2. **Link what you mention.** Type `[[` and pick a function, type, address or page. Or
   right-click something in the Listing or Decompiler and choose **Knowledge Base →
   Link to**.
3. **Come back to it.** Wherever a page mentions the code you're at, it's listed under
   **Mentioned here**, and there's a small page icon in the margin.

Then look at the **Dashboard** (Ctrl+Shift+D) for what's done and what to write about
next. **F1** in the panel opens the help, and the [guide](docs/guide.md) covers
everything: [writing](docs/guide.md#writing), [live embeds](docs/guide.md#live-embeds),
[syncing with a folder](docs/guide.md#syncing-with-a-markdown-folder),
[working as a team](docs/guide.md#collaboration), [scripts](docs/guide.md#scripts) and more.

## AI agents

An agent such as Claude Code can use the Knowledge Base as its memory of a binary, over
[MCP](https://modelcontextprotocol.io): look up what's known before it analyzes
something, and propose what it found. Each proposal waits until you accept, edit or
reject it.

![The Agent Proposals window: an edit of a page with the reason, where to look, and the lines that change, above Accept, Edit and Reject](docs/images/proposals.png)

It's off until you turn it on, under **AI Agent Access** in the panel's menu. **What an
agent reads is sent to the AI service it uses**, so leave it off while a program is open
whose notes have to stay with you. The [guide](docs/guide.md#ai-agents) has the tools
and the details.

## Help and contributing

- Something's wrong, or missing? [Open an issue](https://github.com/NicholasSparks01/GhidraKB/issues/new/choose).
  **About GhidraKB** in the panel's menu has the versions to mention.
- Tried it? [Say how it went](https://github.com/NicholasSparks01/GhidraKB/issues/new?template=feedback.yml),
  also if it all worked. It takes about three minutes.
- For a vulnerability, see [SECURITY.md](SECURITY.md).
- To build it or change it, see [CONTRIBUTING.md](CONTRIBUTING.md). What's planned is in
  the [roadmap](ROADMAP.md).

## License

Apache License 2.0; see [LICENSE](LICENSE).

GhidraKB is an independent project. It isn't affiliated with or endorsed by the
National Security Agency, which develops [Ghidra](https://github.com/NationalSecurityAgency/ghidra).
