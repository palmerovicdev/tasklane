# Notes
Stateless notes that behave like tasks (body, tags, anchors, images, bookmark, search, manual order) in their own view of the Tasklane tool window. Version 3.0.0.
Branch: notes (worktree ../intellij-todo-notes, base e5fb0c8 = 2.34.0). Delivery: ask-on-risk; chain strategy pending before any PR (forecast 1,500–2,500 authored lines). Runner: ./gradlew test "-PlocalIdePath=$HOME/Applications/IntelliJ IDEA.app" (outside the sandbox, in background).

## Specs
- S1: "vamos a hacer que haya un sistema de notas en tasklane, que funcione como mismo funcionan los todos" — notes are created, edited, deleted, searched, tagged, anchored to code, carry images/attachments, bookmarks and manual order, and undo the same way tasks do, per active repository.
- S2: "pero en este caso van para otro lugar que pongas que se vea bien en la interfaz" — notes live in their own view, not mixed with any state list. Decision (user delegated placement): a Tasks | Notes switch, a single icon in the Tasklane tool window header next to the repository selector and filter; the notes view is one more card of the window's CardLayout, not a Content tab and not a state tab. It must work at TasklanePanel.MIN_WIDTH (300 px): badges degrade to icons, no extra lines.
- S3: "y no tienen estados" — a note has no state, completion, checkbox, priority or due date. State, completion, priority and due-date commands (UI, triggers, MCP) never apply to a note.
- S4 (decision, data safety): notes are `task` rows under the reserved pseudo-state `n-note`, which is never part of `config.states` (no tab, not in settings, cannot be deleted). No schema change; `TaskSchema.VERSION` stays 1. Recovery, raw salvage, `.zip` export/import, export-and-remove, attachment GC, counters and repository retention keep covering notes. An older plugin that parks notes into the default state with `extra.origStateId = n-note` must see them restored as notes by this version, including on startup.
- S5: version "3.0.0" (user choice); docs (manual, development, README, CHANGELOG, changeNotes) updated.

## Tasks
- T1 [S3,S4]: inline — domain: reserved note state, reducer guards (cover MCP update/complete too), unpark on startup. DONE: RED = compile failure (NOTE/Unpark unresolved); GREEN = full suite 1143 tests, 0 failures (NoteReducerTest 11, NoteStoreTest 4). Status bar/tabs iterate config.states so notes are excluded; notes never carry due dates so overdue is unaffected; global search exclusion moved to T4. Commit: see L7.
- T2 [S2]: inline — notes view: header switch, notes panel (list, search, paging, grouping none/date/tag, manual order, paste/drop), card note mode. pending.
- T3 [S1,S3]: inline — note dialog built from the shared part of TaskEditDialog; create from the notes view (⌘⌥R there, toolbar +, New Note action in the Keymap); edit/delete/bookmark/tags actions. pending.
- T4 [S1]: inline — integrations: anchors in the editor with a note style, Search Everywhere, MCP note tools and guards on task tools. pending.
- T5 [S5]: inline — version 3.0.0, docs, CHANGELOG, changeNotes, full suite + buildPlugin. pending.

## Log
- L1 (2026-11-09): "vamos a hacer que haya un sistema de notas en tasklane, que funcione como mismo funcionan los todos pero en este caso van para otro lugar que pongas que se vea bien en la interfaz y no tienen estados, revisa a fondo todo y vamos a hacer el plan de impl"
- L2 (2026-11-10): "mira, revisa si tenemos algun plan para hacer notas, si tenemos revisalo a fondo y vamos a comenzar a implementar" — no written plan existed; two read-only explorers mapped data and UI layers.
- L3 (2026-11-10): storage decision A (separate `note` table) vs B1 (reserved pseudo-state). A rejected: older versions' GC would delete note images after 24h, notes-only repositories vanish from the selector, recovery/salvage drop notes, unless VERSION is raised, which makes old versions open the project read-only (TaskDb.kt:249). B1 chosen; spot-checked TaskStore.renormalize/park/unpark (TaskStore.kt:739-882): older versions park with origStateId and never delete.
- L4 (2026-11-10): UI decision: no second Content tab (dropped in 0.6.1 because the header collided at 300 px, TasklaneWindow.kt:30-49), no pseudo-tab in StateTabRow; header switch + CardLayout card.
- L5 (2026-11-10): user chose version 3.0.0 and committed 2.34.0 themselves ("Lo hago yo", then "ya, dale"). Worktree created on branch `notes` from e5fb0c8.
- L6 (2026-11-10): T1 design: `TasklaneConfig.state(NOTE)` returns a synthetic NOTE_STATE (not terminal, UPDATED anchor, manual order) so renormalize never parks notes, unpark restores parked notes, ImportMerge.fit keeps them and the pager pages them by `PageQuery(NOTE)`.
- L7 (2026-11-10): T1 done. Test fixes after first GREEN run: manual order is `ord DESC` (newest on top) and checklist offsets point inside `[ ]`; both were test mistakes, not code. Risk: item 1 (startup Unpark rewrites parked rows whose original state/priority exists; same rule renormalize already applied on settings changes) — independent verifier at feature end.
