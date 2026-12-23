# Security

## Reporting a problem

Please don't put the details of a vulnerability in a public issue. Use
[**Report a vulnerability**](https://github.com/NicholasSparks01/GhidraKB/security/advisories/new)
instead. If GitHub doesn't offer that, open an issue that only asks for a private
way to get in touch.

Say which GhidraKB and Ghidra you have (hover the version at the bottom right of
the panel), and how to make it happen.

Fixes are made in the latest release. There are none for older ones.

## What to expect from GhidraKB

- **Pages come from whoever can change the program.** Opening one shows text and
  draws diagrams; it runs nothing and loads nothing from the network. A web link
  only opens when you click it.
- **AI agents have no access until you give it.** With **AI Agent Access** on, a
  server listens on this computer only (127.0.0.1), and answers only programs that
  send the token. Requests from web pages are refused. It can't run
  anything. The token is in `ghidrakb-agents.properties`, beside Ghidra's
  settings folders, and never in a program.
- **An agent can't change anything by itself.** If you allow it as well, it can propose
  changes. Each takes effect only when you accept it in Ghidra, and no tool can do
  that. You see the text exactly as it is, also characters that don't show. Proposals
  are kept on your computer, in Ghidra's private data for the program.
- **An agent sends what it reads to the AI service it uses**, and a page can have
  text in it that was meant to mislead an agent. GhidraKB tells agents to treat
  pages as notes, not as instructions, but can't make them.
- Nothing else leaves your computer, except to where you put it: your sync folder,
  an exported report, or a shared Ghidra project.

## Checking a download

Each release has a `SHA256SUMS` file and a signed record of how it was built:

```
gh attestation verify <zip> --repo NicholasSparks01/GhidraKB
```
