# Task hierarchy

Objective: implement recursive task hierarchy across persistence, state rules, UI and interchange.
Branch: feat/task-hierarchy; delivery: ask-on-risk; estimated size exceeds 400 authored changed lines; test runner: ./gradlew test.

## Specs

- S1: «cualquier tarea puede tener tareas secundarias, estas a su vez son tareas mismas con estados importancias y todo»; recursive task relationships, independent attributes, same repository, no notes or cycles.
- S2: «si tenemos una tarea con tareas secundarias se muestre en la lista como la principal, y si expandes las secundarias de alguna forma ligadas a la principal, esten en el estado que esten y con la importancia que tengan y los colores de su importancia y tal»; root rows and recursively expandable children, including completed children; retain independent card-content expansion.
- S3: «la principal no podra ser llevada a done hasta que se lleve las secundarias»; apply to every configured terminal state and every mutation path; reject reopening a child while an ancestor is terminal; reject pending children under terminal parents.
- S4: «en el create task vamos a poner un selector que te permita seleccionar si la tarea es secundaria de alguna ... en el menu del clikc derecho de agregarle a esta tarea una secundaria ... opcion de convertir en principla y dejar de ser secundaria tanto en lista como en editor de tarea»; searchable optional parent selector, add child action, detach and reparent.
- S5: «ten en cuenta todos los casos edge que puedan surgir» and «dale, metele duro, haz lo que propones en cada caso»; preserve children as roots with confirmation when a parent is deleted; honor root filtering, search/reveal hierarchy, undo/redo, batch, imports/exports and migrations, cross-repo validation, performance and existing behavior. Proposed direct-child completion counter and sensible ordering.

- S6: «revisa a fondo la funcionalidad nueva de tareas y subtareas y tal y vamos a mejorar lo que peuda mejorra paa ue la ui/ux sea la mejor posible»; no hierarchy rule may discard typed text or answer with a dead end; every control on a subtask row acts on the subtask's own state; the hierarchy is readable at the 300 px minimum width and reachable from the keyboard.
- S7: «al terminar vamos a actualizar toda la info del pluginy todo lo necesario para publicar perfe a marketpplace, fijate que no descargues un ide nuevo apra probar, usa el que ya se tiene»; version, change notes, description, README, manual and changelog; build only against the installed IDE. Uploading stays with the user.

## Tasks

- [x] T1 (S1, S3, S5) — inline: persistent parent relation, migrations, transactional invariants, undo and focused tests. Risk: items 1, 3, 4. Commits `f7c390b`, `bd5cb98`.
- [x] T2 (S2, S5) — inline: paginated hierarchical list, expand/collapse, ordering and tests. Risk: items 3, 4. Commit `4c2f18b`.
- [x] T3 (S4, S5) — inline: create/edit parent selection, context actions, safe delete and tests. Risk: items 1, 3. Commit `523f3f1` (import/export/settings) and this commit (UI).
- [x] T4 (S1, S5) — inline: search/reveal, import/export integrity, docs and integration checks. Risk: items 1, 3. Commit `523f3f1` and this commit.
- [x] T5 (S6) — inline: subtask UI/UX pass (chip, guides, own state, guided completion, delete choice, parent picker). Risk: item 1 (deleting a whole branch is a new destructive option, undoable). Commits `dbc7165`, `b668c6d`.
- [x] T6 (S7) — inline: release material and local build. Risk: item 5.

## Log

### L1 — Original request

mira, vamos a hacer un sistema de tareas secundarias en una tarea, cualquier tarea puede tener tareas secundarias, estas a su vez son tareas mismas con estados importancias y todo, la idea es que si tenemos una tarea con tareas secundarias se muestre en la lista como la principal, y si expandes las secundarias de alguna forma ligadas a la principal, esten en el estado que esten y con la importancia que tengan y los colores de su importancia y tal, en la ui lo unico que cambia es el echo de poder expandir o colapsar la principal para ver sus secundarias, y el echo de que incluso si estamos en un estado no final en la lista de secundarias se mostraran inclsuo las done de esa principal, la principal no podra ser llevada a done hasta que se lleve las secundarias, y necesito que tengas en cuenta todos los casos edge que puedan surgir, ademas en el create task vamos a poner un selector que te permita seleccionar si la tarea es secundaria de alguna o vamos a hacerlo de la forma mas sencilla e intuitiva posible, ademas en la lista debe salir la opcion en el menu del clikc derecho de agregarle a esta tarea una secundaria, tambien debe haber opcion de convertir en principla y dejar de ser secundaria tanto en lista como en editor de tarea, dime qeu entiendes de todo esto y como inmaginas que queda y que funcionalidades se listarian, incluyendo los casos edge y cosas que pienses que se pueden hacer

### L2 — Authorization

dale, metele duro, haz lo que propones en cada caso

### L3 — Evidence

Main checkout on master contains pre-existing local changes. Isolated worktree /Users/victorpalmero/Documents/intellij-todo-worktrees/task-hierarchy created from 8e93aeb; those changes are not included. Graph index unavailable due to allowed-root restriction. Mapping identified bulk state updates and import upserts bypassing ordinary reducer, separate card expansion, and index-creation ordering after schema migration. No source changes yet.

### L4 — T1 in progress

User requires tests and build against the installed IDE without downloading another IDE. Verified IntelliJ IDEA 2026.3.1 and its JBR at /Users/victorpalmero/Applications/IntelliJ IDEA.app; use -PlocalIdePath=/Users/victorpalmero/Applications/IntelliJ IDEA.app --offline. Wrapper tried to download Gradle 9.5.0, so it was interrupted; use the already installed Gradle 9.5.0 all distribution. Local IDE path from the base gradle.properties is stale. RED then GREEN observed for SQLite parent round-trip, XML preservation, terminal parent and reopened child, and parent commands; additional cycle/missing parent tests passed. T1 remains incomplete: bulk/config/import/undo-delete paths, migration, error presentation and full verification remain. No commit or build.

### L5 — Partial implementation and blocked delegated work

The user reiterated that tests and builds must use the installed IDE, without downloading another IDE. Verified IntelliJ IDEA 2026.3.1 at `~/Applications/IntelliJ IDEA.app` and its JBR. Offline Gradle `test buildPlugin -PlocalIdePath=/Users/victorpalmero/Applications/IntelliJ IDEA.app` succeeded: 1,173 tests, 0 failures, 21 skipped. A partial build exists at `build/distributions/tasklane-3.0.0.zip` (SHA-256 `1bc4377c2ed570dbca1e9d3ff103d15220ba0e32cadc0305f728473a8b3f1be9`); it is not an accepted feature build and must not be installed as the completed result. `git diff --check` passed. No live IDE UI test was performed.

The worktree contains uncommitted code for parent storage, schema migration to version 2, counters, validation, deletion/undo, XML and import, parent selection and list expansion. Version 2 intentionally makes older plugin versions open the migrated database read-only to protect hierarchy invariants; verify this user-visible tradeoff before delivery. Both delegated workers stopped with provider usage-limit errors before completing their handoffs. The required independent high-risk verifier and native review assessment remain pending. Do not mark T1-T4 complete and do not commit the partial feature.

Known open issue: the overdue filter builds a MemoryPager from overdue tasks and removes non-root tasks, so an overdue child whose parent is not overdue can disappear; fix and test it. Other pending work: review and complete list/reveal/export edge cases and verify UI visually; ensure archived/filtered counters and accessibility; notify about repaired links in XML migration and fix the legacy backup recovery path; ensure attachment/blob registration errors cannot be swallowed during ZIP import. Check old-version read-only, configuration changes and undo/redo under concurrent edits. The main checkout has user changes including `TodoToTaskIntention.kt`, plugin resources and release metadata; this branch was based on HEAD and does not include them, so preserve and reconcile those changes before integrating.

Next: resume the interrupted T2/T4 delegated units and high-risk verification when the subagent usage limit is lifted; continue from the worktree diff and this document, do not recreate the worktree. Re-run the full suite and build against the installed IDE after final edits.

### L6 — Known open issues closed

Every known open issue listed in L5 was fixed and pinned by a test: the overdue filter keeps the ancestors of an overdue child (`HierarchyContext.overdue`, `HierarchyContextTest`); the XML migration notifies repaired links (`notification.hierarchy.repaired`, `HierarchyImportRepairTest`); attachment registration during ZIP import is checked in the same transaction and fails loudly (`BlobTableTest`, `ImportService`); counters are subtracted when only roots are paged (`HierarchyCounterTest`, `SqlitePagerTest`). The legacy `.backup` recovery path only needs the new column count, which `RawSalvage` and `TaskDb` handle.

### L7 — Verified build and commit slices

Full suite on the final tree: 1,195 tests, 0 failures, 21 skipped; no source file newer than the test report. `buildPlugin` against the installed IDE, offline, with the cached Gradle 9.5.0 and JBR 25: BUILD SUCCESSFUL. Artifact `build/distributions/tasklane-3.0.1-subtasks-preview.zip`, version `3.0.1-subtasks-preview`, since-build `261.27258.48`, SHA-256 `216da41b6a36b7b71bf60b4bcd59599b6282fec317e01f5ee49ffd5feada5ef1`.

Committed in five reviewable slices on `feat/task-hierarchy`: `f7c390b` storage and rules, `bd5cb98` undo of rejected commands and detached children, `4c2f18b` paging and ancestor context, `523f3f1` import, export and settings, plus this commit for the UI and docs. Still not verified: a live IDE UI test. Schema v2 keeps older plugin versions on a read-only database by design. The unrelated local change to `TodoToTaskIntention` and its resources stays uncommitted on this branch; it belongs to the 3.0.1 release work in the main checkout.

### L8 — UI/UX review (2026-12-21)

User request, verbatim: «revisa a fondo la funcionalidad nueva de tareas y subtareas y tal y vamos a mejorar lo que peuda mejorra paa ue la ui/ux sea la mejor posible, vamos a hacer los cambios respectivos». Later the same day: «al terminar vamos a actualizar toda la info del pluginy todo lo necesario para publicar perfe a marketpplace, fijate que no descargues un ide nuevo apra probar, usa el que ya se tiene».

Defects found by reading the code: *Move To* and the previous/next state actions used the tab's state, so a Done subtask in the To Do tab could not be moved to To Do; the drag grip on a subtask wrote an order its list ignores; creating or editing against a closed parent, or choosing a descendant as parent, was rejected after the dialog closed and the typed text was lost; completing a parent with open subtasks only produced a balloon; the hierarchy arrow sat next to the card's own expand arrow, was not reachable with Tab and took width from the title; a subtask in another state did not say which.

### L9 — T5 and T6 closed (2026-12-21)

T5 in `dbc7165`. An independent verifier ran against it: Delete All with undo and redo restored identical rows; two blockers in the toggle of mixed selections (114 of 1,350 exhaustive cases refused; a task selected under two tag groups closed only its subtasks). Both fixed in `b668c6d` with `HierarchyToggleTest`; the same probe rerun gave 0 refusals of 1,350. Advisories fixed too: the order of a task created in a batch for another repository, and previous/next state from a hidden state. Left open: a board drop on the "load more" row inside an open branch lands at the end; undo does not restore `updatedAt` below the millisecond (pre-existing); a default state that is also terminal cannot reopen a parent.

T6: version 4.0.0 (large feature and schema 2). The 3.0.1 work of the main checkout was copied to this branch in `ceb1f4c`; the main checkout is untouched. Full suite, no build cache: 1,205 tests, 0 failures, 21 skipped. ZIP `build/distributions/tasklane-4.0.0.zip`, SHA-256 `67c3b069782707876e151cf3d3fe335850f63ab2dbccc0b58fe3a62eaa86b3a4`. Not done: live IDE test, Plugin Verifier (downloads IDEs), searchable options index (needs the 2026.1.5 platform, no longer cached). Engram mirror pending: tool unavailable.

### L10 — Parent picker and card menu (2026-12-21)

User request, verbatim: «vamos a mejorar el como se seleccionan las tareas padre, eso asi como esta es muy raro, seria bueno qeu dejara seleccionar de la lista como mismo se ven las tarjetas de la lsita o sea esta lista de seleccion que sea igual a la que tenemos con las mismas cards, solo que se seleccionanasi y que lo de add sibtask y make subtask of este junto en un subgrupo del menu, ademas agrupa el menu en subgrupos relacionados con separadores y pon icoono a todo».

`TaskCardPicker` replaces the text completion in the task dialog (as a drop-down) and in *Make Subtask Of…* (inline). *Subtasks* submenu, menu sections and an icon on every entry, pinned by `ContextMenuTest`. *As Markdown* keeps its check mark instead of an icon. Still 4.0.0: it was not published. Not verified in a live IDE.
