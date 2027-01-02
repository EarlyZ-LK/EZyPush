# Changelog

## 3.18

- Run details show jobs, steps and the error log, with re-run and cancel.

## 3.17

- Compare with GitHub uses the same screen as branch compare, with a clear up-to-date state.

## 3.16

- Run a workflow from the Actions screen, with a branch and optional inputs.

## 3.15

- Branch compare opens its own screen with ahead/behind, commits, colour-marked files and line changes.
- File cards show the file name first, with its folder underneath.

## 3.14

- A repository with no release now shows an error instead of "No update available".
- A typed update source is saved only after its release check succeeds.
- Tagged releases use a signed, non-debuggable release build.

## 3.13

- A rejected push keeps the commit, working files and a clean tree.
- Branch rename moves the draft; branch creation no longer copies it; deletion lets users keep or discard the draft.
- Confirming a review commits the reviewed copy, and asks for a new review if inputs or the branch changed.
- Typed text is kept when the first repository is chosen.
- File rename and delete work during push review.
- Temporary import copies are removed on cancel, failure, replacement and at startup.
- File and ZIP import runs in the background.
- First-repository draft transfer now persists the destination draft and removes the unassigned copy atomically.
- Ignored requested files are identified before commit; users may explicitly commit the remaining inputs without losing ignored inputs.
- Active-branch deletion warnings include live typed content and offer draft preservation.
- ZIP import is based on one captured archive copy, so duplicate checks and imported bytes match.
- Removing written-file inputs offers to keep typed text separately or discard it.
- Staging copies are also removed when an activity is destroyed during import or review.
- Branch rename and deletion update only local refs and checkout; they no longer remove the entire repository folder.
- Added regressions for draft transfer, ignored paths, active drafts, ZIP snapshots, separate typed drafts, staging cleanup and local branch safety.
- Ignore checks now honor index entries, nested `.gitignore` rules, negation, repository excludes and the configured global excludes file.
- Branch renames preflight local and fetched remote ref conflicts, drafts move rather than copy, and first-repository selection uses one saved draft snapshot.
- Preview and push refresh remote refs before ignore checks; local-only commits remain offline.

## 3.11

- Made local-commit discard branch-scoped, blocked it when the remote branch is missing, and added a commit/file review before confirmation.
- Expanded Preview and Compare to show the target branch, outgoing and incoming commits, affected files, and the number of commits to push.
- Preserved repository-and-branch drafts (including attachments and file-name overrides); written content now requires a path.
- Added duplicate destination detection with explicit replace, rename, and remove options.
- Corrected diverged-branch Pull reporting and added Compare, Merge, and push-only retry recovery after rejected pushes.
- Distinguished the target branch from the checked-out branch and refreshed repository/account status after authentication changes.
- Kept the last valid update source when edited input is invalid and added inline GitHub App setup validation.
- Added JVM regression tests for Git branch preservation/comparison, retry decisions, draft isolation, input validation, and status labeling.
# EZyPush v3.12

- Added transactional staged file imports with backup and rollback for failed selected-file, ZIP or commit operations.
- Added a mandatory outgoing-commit review before direct Commit & push publication.
- Preserved drafts before the first repository is selected and isolated branch drafts across creation, rename and deletion.
- Refreshed attachment rows whenever drafts or branches change.
- Expanded the written-file editor and focused the missing path field during validation.
- Corrected Preview empty states and proposed-versus-existing commit counts.
- Fixed all JGit `updateRef` calls in the regression test suite.
