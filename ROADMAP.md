# Roadmap to GhidraKB 1.0

1.0 is one tested build that runs on every supported Ghidra, and the release
where AI agents can read the Knowledge Base over MCP and propose changes, with
a person approving each one. The build and the testing come first, so the new
features land on solid ground.

## Supported Ghidra versions

The newest Ghidra line and the three before it: today 12.2, 12.1, 12.0 and
11.4 (from 11.4.3). The oldest line is only dropped in a minor release,
announced one release ahead.

A release is compiled once, against the oldest supported Ghidra, and that same
build is tested on all of them. Ghidra warns about an extension unless its
version is exactly Ghidra's own, so each release has a copy labelled for each
version. When a new Ghidra comes out, the existing release is tested on it and
gets another label; a new GhidraKB release is only needed if something broke.

## Milestones

| Version | Work | Done when |
|---|---|---|
| **0.10** One build (released) | Single build, labelled copies, GhidraKB's own version shown in the panel | The same file passes on all supported versions |
| **0.11** Release safety (released) | [Testing and CI](#testing-and-ci), below | A broken zip, upgrade or panel can't be released |
| **0.12** Stable base (released) | Storage version marker, page history, scripting API | Older sample programs open with nothing lost |
| **0.13** MCP: read (released) | Server, setup screen, read tools | MCP's conformance tests pass, and it works in Claude Code and one other client |
| **0.14** MCP: propose (released) | Proposals and the review inbox | Nothing an agent writes takes effect without approval |
| **0.15** Ready for others (released) | First-run guide, About window, project art, compatibility checks, guide | What 1.0 promises to keep is tested |
| **1.0-rc** | No new features: docs, manual checks, outside testers | No known data-loss or crash bugs |
| **1.0** | Publish | All of the above |

After 1.0:

- **1.1**: carry notes over to a new build of the same binary, and flag pages
  whose code has changed since they were written.
- **1.2**: images in pages; search and links across all programs in a project.

From 1.0 on, the page format, link syntax, synced files, scripting API and MCP
tools stay compatible until 2.0.

## Testing and CI

In place from 0.11. Before a change is merged, and again before anything is
published, the built zip has to pass:

| Check | Where |
|---|---|
| Unit tests, on the exact build that ships | Every supported Ghidra |
| Installing the zip, then writing, saving and reopening a page | Every supported Ghidra |
| The panel, editor, margins and dialogs in a real CodeBrowser | Every supported Ghidra |
| MCP's own conformance tests, and MCP Inspector | Newest Ghidra |
| Programs saved by older releases, back to 0.1.0 | Every supported Ghidra |
| Page format, links, synced files, `kb.api` and agent tools are as recorded | Every supported Ghidra |
| Check-in and merge with two users on a Ghidra Server | Every supported Ghidra |
| All but the last on other systems | Windows and macOS, newest Ghidra |
| Code scanning, and known vulnerabilities in dependencies | Every pull request |

Downloads (Ghidra, Gradle, libraries) are checked against recorded checksums, CI
actions are pinned, and releases come with checksums and signed build records.

**Releasing** is a deliberate step: each merge to `main` updates a development
build, and a stable release goes through a release candidate and a short manual
checklist. [CONTRIBUTING.md](CONTRIBUTING.md#releases) has the steps.

## 1.0 features

**MCP server.** There are plenty of MCP servers for Ghidra's decompiler and for
editing programs. This one works beside them, as an agent's shared memory of a
binary.

- *Read*: search pages, read a page, what's known about a function, subsystems,
  coverage, and what to document next.
- *Propose*: new pages, edits, tags, statuses and subsystem members.
- *Safety*: off by default, reachable from this computer only, with an access
  token, and no tool that runs scripts. Setting it up says plainly that notes go
  to whichever AI service is connected.
- No direct-write mode in 1.0: every change an agent makes needs approval.

**Review inbox.** Each proposal as a diff, with its author and links to the
evidence: accept, edit or reject it.

**Page history.** Compare and restore earlier versions of a page, even after
closing Ghidra.

**Scripting API.** The same functions for Ghidra scripts and headless use.

**Storage version marker.** From 0.12 on, GhidraKB recognizes pages stored in a
later format, leaves them as they are and says so. It has to come before 1.0:
older versions would show them as garbled text.

## Presentation

- GitHub: a short demo.
- In Ghidra: a short first-run guide and an About entry (in 0.15).
