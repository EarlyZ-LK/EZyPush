# Changelog

## 3.11

- Made local-commit discard branch-scoped, blocked it when the remote branch is missing, and added a commit/file review before confirmation.
- Expanded Preview and Compare to show the target branch, outgoing and incoming commits, affected files, and the number of commits to push.
- Preserved repository-and-branch drafts (including attachments and file-name overrides); written content now requires a path.
- Added duplicate destination detection with explicit replace, rename, and remove options.
- Corrected diverged-branch Pull reporting and added Compare, Merge, and push-only retry recovery after rejected pushes.
- Distinguished the target branch from the checked-out branch and refreshed repository/account status after authentication changes.
- Kept the last valid update source when edited input is invalid and added inline GitHub App setup validation.
- Added JVM regression tests for Git branch preservation/comparison, retry decisions, draft isolation, input validation, and status labeling.
