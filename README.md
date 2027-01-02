# EZyPush

Commit and push to public or private GitHub repositories from Android, with GitHub sign-in or a deploy key.

**Version 3.18** · Android 8.0 or later

## Quick start
1. Download the APK from this repository’s **Releases** page, install it and open **Repos**.
2. Tap **Sign in with GitHub**, enter the code on GitHub, then **Choose repository access**.
3. Tap **Add from GitHub** and pick your repositories.
4. On **Commit**, choose the repository and branch. Tap the profile at the top to set the commit author.
5. Tap **Files**, **ZIP** or **Write**. **Folder** applies to imported files and ZIP contents; written file paths start at the repository root.
6. Enter a message, tap **Preview**, then **Commit & push**.

### Deploy key instead of sign-in
Add `owner/name` on **Repos**, tap **Copy key**, then add it on GitHub under repo > Settings > Deploy keys with **Allow write access**. Each repository has its own key.

## Features
- **Staging:** individual files, ZIP archives or text written in the app. Tap ✕ to remove an item; drafts are kept separately by repository and branch.
- **Files:** **Sync > View files** browses the local copy, with formatted Markdown, images and text. Edit, rename, move or delete files.
- **Account:** the top-right button shows your GitHub picture and handles sign-in, sign-out and the commit author.
- **Local work:** **Clone**, **Fetch**, **Commit locally**, **Push local commits** and **Advanced → Discard local commits**. Discard reviews the affected branch and never removes other local branches.
- **Review:** **Preview** shows the destination branch, all commits to publish and all affected files; tap a file to see its lines. Duplicate paths require an explicit replace or input change. Confirming publishes the reviewed copy; changed inputs or a moved branch need a new review.
- **Actions:** **Actions runs** shows running and recent workflow runs for one or all saved repositories. Private repositories need sign-in. **Run workflow** starts one for the selected repository. Tap a run for jobs, steps, the error log, re-run and cancel.
- **Releases:** **Releases** lists the selected repository’s releases, notes and files. Private repositories need sign-in.
- **History and branches:** under **Sync**, view recent commits and their changes, or create, rename and delete branches.
- **Conflicts and log:** **Sync → Merge** asks which version of each conflicting file to keep. **Operation log** lists recent results.
- **Sync:** **Pull**, **Compare with branch** and **Save copy as ZIP**.

## Updates
The app checks the latest GitHub release when it opens, and from **Settings > App update**. It offers only versions newer than yours. A typed update repository is saved after its release check succeeds. A private repository needs GitHub sign-in access.

To publish, run **Actions > Build APK** with a new **Release tag** such as `v3.14`. The tag sets the app version, and the release gets a signed, non-debuggable APK.

## Build it yourself
Android Studio: **Build > Build APK**. GitHub Actions: push the project; the **Build APK** run tests it and uploads a debug build as `EZyPush-apk`.

1. **Signing:** add the Actions **secrets** `SIGNING_KEY` and `SIGNING_PASSWORD`. Keep a private backup and never commit them.
2. **GitHub sign-in:** create a GitHub App with **Device Flow** enabled, webhook off, **Contents: Read and write** and **Actions: Read and write** (plus **Workflows: Read and write** to push workflow files). Allow **Any account** if others will use it.
3. Add the Actions **variables** `CLIENT_ID` and `APP_SLUG` (the name in `github.com/apps/NAME`). No client secret is used. Without them, the app asks on first sign-in.

A build signed with your own key cannot install over one signed with another key.

## Notes
- Sign-in tokens are encrypted with Android Keystore and sent only to GitHub.
- Commits target the default branch until you switch. The target is remembered per repository and distinguished from the currently checked-out local branch.
- Removing a repository deletes its local copy, deploy key and unpushed commits from the phone. GitHub is not changed.
- Uninstalling clears your sign-in, keys and local copies.
- The first push clones the full repository, so large repos take longer.
