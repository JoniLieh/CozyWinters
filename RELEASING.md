# Releasing CozyWinters

GitHub Releases (and Modrinth uploads when configured) are automated via [`.github/workflows/release.yml`](.github/workflows/release.yml).

## One-Time Modrinth Setup
1. Create a **Personal Access Token (PAT)** on Modrinth with these minimal scopes:
   - **Projects:** `Read projects` *(add `Write projects` only if you want CI to sync project info)*
   - **Versions:** `Create versions`, `Read versions`, `Write versions`
2. In your GitHub repository go to **Settings → Secrets and variables → Actions → New repository secret**:
   - Name: `MODRINTH_TOKEN`
   - Value: *(paste the Modrinth PAT)*

## Creating a New Release
1. Bump `version` in `build.gradle.kts` (e.g. `1.0.5`).
2. Commit and push to `main`:
   ```powershell
   git add build.gradle.kts
   git commit -m "v1.0.5: <short summary>"
   git push
   ```
3. Create and push the matching `v*` tag:
   ```powershell
   git tag v1.0.5
   git push origin v1.0.5
   ```
4. GitHub Actions automatically builds `CozyWinters-<version>.jar` with Java 25, creates the GitHub Release with generated release notes, attaches the JAR, and publishes it to Modrinth (if `MODRINTH_TOKEN` is set).
