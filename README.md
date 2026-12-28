# RepoPush

Commit and push to a public or private GitHub repo from Android, using a deploy key.

## Build the APK
- **Android Studio:** open this folder, then Build > Build APK.
- **GitHub Actions:** put these files in a repo, then open Actions > Build APK and download `RepoPush-apk`.
  If the hidden `.github` folder doesn't upload, create `.github/workflows/build.yml` in GitHub's web editor and paste its contents.

## One-time signing setup
In the app's repo, go to Settings > Secrets and variables > Actions and add `SIGNING_KEY` and `SIGNING_PASSWORD`. Keep a private backup of both and never commit them.

## Updating the app
Each build on `main` or `master` publishes the APK to the `apk` branch. Enter this repo under **App update repo** and tap **Update app**. Its deploy key must be added to the repo. Allow "Install unknown apps" if Android asks.

## Use
1. Open ☰ > **Repo setup**, add `owner/name` and tap **Copy key**.
2. On GitHub: repo > Settings > Deploy keys > Add deploy key. Tick **Allow write access**.
3. On **Commit**, choose the repository and set the commit author.
4. Choose files or a zip, or write a file, then tap **Commit & push**.

## Repo setup
Open ☰ > **Repo setup** to add, edit or delete repos and copy each deploy key. Editing keeps the key. Deleting removes it from the phone only. Set the commit author in the **Commit** section.

## Menu
Tap ☰ for **Commit**, **Repo setup**, **Pull & compare**, **Settings** (dark mode) and **App update**.

A short guide appears on first launch. Open it again from ☰ > **How to use**.

## Chosen files
Chosen files and zips are listed on **Commit**. Tap ✕ to remove one. Switching repository clears them.

## Local repo
**Clone** and **Fetch** keep a copy on the phone. **Commit to local** saves without pushing, **Compare with GitHub** shows what differs and **Push** uploads it. **Discard local commits** returns to the GitHub version.

## Viewing files
**View files** opens the files in the local copy. In **Preview changes** or **Compare with GitHub**, tap a file to see added and removed lines.

## Preview
In the change list, a green **+** marks a new file and an amber dot marks a modified one.

Before pushing, tap **Preview changes** to list the files the commit would add or modify.

## Pull and compare
Open ☰ > **Pull & compare**. **Pull** lists new commits, **Compare with branch** shows how two branches on GitHub differ, and **Save copy as zip** exports the latest files.

## Notes
- A deploy key works for one repo only. Each repo you enter gets its own key.
- Commits go to the default branch until you switch. The choice is remembered for each repo.
- Private keys stay in the app's private storage. Uninstalling deletes them; remove the old key on GitHub.
- Builds signed with the same secrets install over each other and keep your deploy keys.
- The first push clones the full repo, so large repos take a while.
