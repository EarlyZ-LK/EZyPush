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
1. Enter `owner/name`, your name and email.
2. Tap **Copy deploy key**.
3. On GitHub: repo > Settings > Deploy keys > Add deploy key. Paste it and tick **Allow write access**.
4. To use another branch, tap **Branch** and pick one.
5. Choose files and/or write a text file, add a message, tap **Commit & push**.

**Zip upload:** tap **Choose zip** to unpack a zip into the repo (or into the folder you entered), including hidden files like `.github` and `.gitignore`. It adds and replaces files but never deletes them. Files matched by `.gitignore` are skipped.

## Repository list
Tap **My repositories** to choose a saved repo, add the one you typed or remove it. Repos you use are added automatically. Removing one keeps its deploy key on the phone.

## Menu
Tap ☰ for **Commit**, **Settings** (name, email, dark mode) and **App update**.

A short guide appears on first launch. Open it again from ☰ > **How to use**.

## Preview
Before pushing, tap **Preview changes** to list the files the commit would add or modify.

## Pull and compare
Open ☰ > **Pull & compare**. **Pull** lists new commits, **Compare with branch** shows how two branches on GitHub differ, and **Save copy as zip** exports the latest files.

## Notes
- A deploy key works for one repo only. Each repo you enter gets its own key.
- Commits go to the default branch until you switch. The choice is remembered for each repo.
- Private keys stay in the app's private storage. Uninstalling deletes them; remove the old key on GitHub.
- Builds signed with the same secrets install over each other and keep your deploy keys.
- The first push clones the full repo, so large repos take a while.
