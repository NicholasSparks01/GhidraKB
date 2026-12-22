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
| **0.10** One build | Single build, labelled copies, GhidraKB's own version shown in the panel | The same file passes on all supported versions |
| **0.11** Release safety | [Testing and CI](#testing-and-ci), below | A broken zip, upgrade or panel can't be released |
| **0.12** Stable base | Storage version marker, page history, scripting API | Older sample programs open with nothing lost |
| **0.13** MCP: read | Server, setup screen, read tools | MCP's conformance tests pass, and it works in Claude Code and one other client |
| **0.14** MCP: propose | Proposals and the review inbox | Nothing an agent writes takes effect without approval |
| **1.0-rc** | No new features: docs, manual checks, outside testers | No known data-loss or crash bugs |
| **1.0** | Publish | All of the above |

After 1.0:

- **1.1**: carry notes over to a new build of the same binary, and flag pages
  whose code has changed since they were written.
- **1.2**: images in pages; search and links across all programs in a project.

From 1.0 on, the page format, link syntax, synced files, scripting API and MCP
tools stay compatible until 2.0.

## Testing and CI

| Gap | Fix |
|---|---|
| The finished zip is never installed in Ghidra | Install it in each version, then create, save and reopen a page |
| No interface tests in the repo | Run the real panel, editor, margins and dialogs on a virtual display in CI |
| No upgrade tests | Keep sample programs saved by older releases and open them in every build |
| Shared-project merging is documented but untested | Test check-in and merge with two users on a local Ghidra Server |
| Linux only | Add Windows and macOS, mainly for folder sync |
| `main` is unprotected | Require passing checks before merging |
| Few supply-chain checks | Verify the Ghidra download, pin CI actions, scan code and dependencies, publish checksums and signed build records |

**Releasing** changes along with this: each push to `main` updates a development
build, and a stable release is a deliberate step -- a release candidate, a short
manual checklist, then publishing.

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

**Storage version marker.** Pages don't record which format they're in. It has to
come before 1.0: without it, a field added later would show up in older versions
as part of the page's text.

## Presentation

- GitHub: description, topics, screenshots, a short demo.
- Changelog, security policy, issue templates, support table, and a note that
  GhidraKB isn't affiliated with the NSA.
- In Ghidra: a short first-run guide and an About entry.
