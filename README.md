# RepoPush

Commit and push to a public or private GitHub repo from Android, using a deploy key.

## Build the APK
- **Android Studio:** open this folder, then Build > Build APK.
- **GitHub Actions:** put these files in a repo, then open Actions > Build APK and download `RepoPush-apk`.
  If the hidden `.github` folder doesn't upload, create `.github/workflows/build.yml` in GitHub's web editor and paste its contents.

## One-time signing setup
In the app's repo, go to Settings > Secrets and variables > Actions and add `SIGNING_KEY` and `SIGNING_PASSWORD`. Keep a private backup of both and never commit them.

## Updating the app
Each build on `main` or `master` publishes the APK to the `apk` branch. Open **Settings > App update**, enter this repo under **App update repo** and tap **Update app**. Its deploy key must be added to the repo. Allow "Install unknown apps" if Android asks.

## Use
1. Open **Repos**, add `owner/name` and tap **Copy key**.
2. On GitHub: repo > Settings > Deploy keys > Add deploy key. Tick **Allow write access**.
3. On **Commit**, choose the repository and branch. Tap the profile at the top to set the commit author.
4. Tap **Files**, **ZIP** or **Write**. Set **Folder** for imported files and ZIP contents. Written file paths start at the repository root.
5. Enter a commit message, tap **Preview** to check changes, then tap **Commit & push**.

## Repo setup
Open **Repos** to add, edit or delete repos and copy each deploy key. Tap a repo name to open it on **Commit**. Renaming keeps the key and removes the local copy, including unpushed commits. Deleting removes the repo and key from this phone only.

## Navigation
Use the bottom tabs to switch between **Commit**, **Sync**, **Repos** and **Settings**. Settings includes dark mode, commit author, app updates and the guide.

A short guide appears on first launch. Tap the question mark to reopen it.

## Chosen files
Chosen files and zips are listed on **Commit**. Tap ✕ to remove one. Switching repository clears them.

## Local repo
On **Sync**, **Clone** and **Fetch** keep a copy on the phone. **Commit to local** on the Commit tab saves without pushing. On **Sync**, **Compare with GitHub** shows what differs and **Push local commits** uploads it. **Discard local commits** returns to the GitHub version.

## Viewing files
**Sync > View files** opens the files in the local copy. In **Preview** or **Compare with GitHub**, tap a file to see added and removed lines.

## Preview
In the change list, a green **+** marks a new file and an amber dot marks a modified one.

Before pushing, tap **Preview** to list the files the commit would add or modify.

## Pull and compare
Open **Sync**. **Pull** lists new commits, **Compare with branch** shows how two branches on GitHub differ, and **Save copy as ZIP** exports the latest files.

## Notes
- A deploy key works for one repo only. Each repo you enter gets its own key.
- Commits go to the default branch until you switch. The choice is remembered for each repo.
- Private keys stay in the app's private storage. Uninstalling deletes them; remove the old key on GitHub.
- Builds signed with the same secrets install over each other and keep your deploy keys.
- The first push clones the full repo, so large repos take a while.
