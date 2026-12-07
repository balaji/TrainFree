# Android Google Play Release Automation

The [Android Play Release](/.github/workflows/android-play-release.yml) workflow builds a signed `.aab` (`:androidApp:bundleRelease`), uploads it with R8 mapping symbols to Google Play Console's Closed Testing (`alpha`) track, and opens a PR to keep `main` one version ahead of the released build.

It only runs when you push a tag matching `android-v*` (or manually trigger it via **Run workflow**). Merges to `main` never trigger an upload.

## 1. One-Time Google Cloud & Play Console Setup

> **Prerequisite:** The very first AAB for `dev.balaji.moonrose.trainfree` must be uploaded manually once in Google Play Console before the Play Publishing API can accept automated uploads.

1. In [Google Cloud Console](https://console.cloud.google.com/), select your project and enable the **Google Play Android Developer API** (`androidpublisher.googleapis.com`).
2. Under **IAM & Admin → Service Accounts**, create a Service Account (e.g. `github-play-uploader`) and create a **JSON key** for it.
3. In **Google Play Console → Users and permissions → Invite new users**, add the service account email (`...@....iam.gserviceaccount.com`) and grant it **Release to testing tracks** (and **Release apps to production** if you later promote via workflow dispatch) for **Train Free** (`dev.balaji.moonrose.trainfree`).

## 2. GitHub Repository Setup

Add these secrets under **Settings → Secrets and variables → Actions** in GitHub:

| Secret | Value |
| --- | --- |
| `TRAINFREE_UPLOAD_KEYSTORE_BASE64` | Base64-encoded upload keystore file |
| `TRAINFREE_UPLOAD_STORE_PASSWORD` | Upload keystore password |
| `TRAINFREE_UPLOAD_KEY_ALIAS` | Upload key alias |
| `TRAINFREE_UPLOAD_KEY_PASSWORD` | Upload key password |
| `PLAY_SERVICE_ACCOUNT_JSON` | Full JSON contents of the Google Cloud service account key |

On macOS, copy the base64-encoded keystore to your clipboard with:

```bash
base64 -i path/to/upload-keystore.jks | pbcopy
```

Also enable PR creation for GitHub Actions under **Settings → Actions → General → Workflow permissions**: check **Allow GitHub Actions to create and approve pull requests** so the post-release `bump-main` job can open the version bump PR.

## 3. Cutting a Release (Branch & Tag)

Because `main` is always kept one version ahead (e.g. `1.1.3 (6)` after `1.1.2 (5)` was released), cutting a patch release requires no manual version edit:

1. Branch off `main` (which already contains the target `versionName` and `versionCode`):

   ```bash
   git checkout main && git pull
   git checkout -b release/1.1.3
   git push -u origin release/1.1.3
   ```

   *(If this release is a minor or major bump instead of a patch, update `versionName` in `androidApp/build.gradle.kts` on the release branch and commit before tagging.)*

2. Tag the release branch commit and push the tag to build and upload the `.aab` to Closed Testing (`alpha`):

   ```bash
   git tag android-v1.1.3
   git push origin android-v1.1.3
   ```

3. Once the Play Store upload succeeds, the workflow automatically opens (or updates) a **Bump Android version to ...** PR targeting `main` (e.g. `1.1.4 (7)`). Review and merge it so `main` stays one version ahead (adjust `versionName` on that PR branch if the next release will be a minor or major bump).

## Notes

- **Hotfixes on an existing release branch:** Increment `versionCode` in `androidApp/build.gradle.kts` on the release branch and include it in the tag with a `+` suffix, e.g.:

  ```bash
  git tag android-v1.1.3+7
  git push origin android-v1.1.3+7
  ```

  When `bump-main` runs after a hotfix upload, it preserves `main`'s higher `versionName` (e.g. `1.1.4`) and bumps `main`'s `versionCode` to stay strictly greater than the hotfix (`max(main_version_code, released_version_code + 1)`).

- **Manual override / Draft apps:** You can run the workflow manually from **Actions → Android Play Release → Run workflow** to pick a different track (`alpha`, `internal`, `beta`, `production`, or a custom closed track name) or `status: draft` (required by Play Console if the app has not yet been published past Draft state).
