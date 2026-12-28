# RepoPush

Commit and push to a public or private GitHub repo from Android, using a deploy key.

## Build the APK
- **Android Studio:** open this folder, then Build > Build APK.
- **GitHub Actions:** put these files in a repo, then open Actions > Build APK and download `RepoPush-apk`.
  If the hidden `.github` folder doesn't upload, create `.github/workflows/build.yml` in GitHub's web editor and paste its contents.

## Use
1. Enter `owner/name`, your name and email.
2. Tap **Copy deploy key**.
3. On GitHub: repo > Settings > Deploy keys > Add deploy key. Paste it and tick **Allow write access**.
4. To use another branch, tap **Branch** and pick one.
5. Choose files and/or write a text file, add a message, tap **Commit & push**.

## Notes
- A deploy key works for one repo only. Each repo you enter gets its own key.
- Commits go to the default branch until you switch. The choice is remembered for each repo.
- Private keys stay in the app's private storage. Uninstalling deletes them; remove the old key on GitHub.
- Each CI debug build may be signed differently, so updating can require an uninstall.
- The first push clones the full repo, so large repos take a while.
