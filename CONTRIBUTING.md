# Contributing to GlucoWatch

Start with [development setup](docs/development.md): install the tools, clone, create a
phone or watch AVD, and run the app with demo data. You need no sensor, account or physical
device. This page covers the next steps: a branch, checks, a commit and a pull request.

[Branch](#1-fork-and-create-a-branch) · [Change and check](#2-make-and-check-your-change) ·
[Open a PR](#3-commit-push-and-open-the-pull-request) · [Report a problem](#reporting-a-problem)

## 1. Fork and create a branch

1. Sign in to GitHub and fork [GlucoseDAO/glucowatch](https://github.com/GlucoseDAO/glucowatch).
2. Clone **your fork**, replacing `YOUR_USERNAME` with your GitHub username:

   ```text
   git clone https://github.com/YOUR_USERNAME/glucowatch.git
   cd glucowatch
   git remote add upstream https://github.com/GlucoseDAO/glucowatch.git
   ```

   If you already cloned the project using the development guide, keep that clone.
   Check `git remote -v` first. For a clone whose only remote is the project's `origin`,
   rename it and add your fork:

   ```text
   git remote rename origin upstream
   git remote add origin https://github.com/YOUR_USERNAME/glucowatch.git
   ```

3. With no uncommitted changes, update `main` and create a branch:

   ```text
   git switch main
   git pull --ff-only upstream main
   git switch -c fix/describe-your-change
   ```

Choose a short branch name describing the change. Contributors send branches for review;
committing directly to upstream `main` requires maintainer authorization.
For a substantial feature or dependency change, discuss the proposal in an issue before
implementation. A focused fix can go straight to a PR.

## 2. Make and check your change

Keep one purpose per pull request. Put shared logic in `core/` where practical and add
meaningful tests for behavior changes. Use [AGENTS.md](AGENTS.md) for architectural and
release constraints; do not change app versions for an ordinary contribution.

From the repository root, run:

Windows PowerShell:

```powershell
.\gradlew.bat --console=plain --max-workers=2 :core:check
.\gradlew.bat --console=plain --max-workers=2 :app:assembleDebug :watchface:assembleDebug :phone:assembleDebug
```

macOS/Linux:

```bash
./gradlew --console=plain --max-workers=2 :core:check
./gradlew --console=plain --max-workers=2 :app:assembleDebug :watchface:assembleDebug :phone:assembleDebug
```

`:core:check` runs tests and checks compatibility with Android API 29. Test the changed
UI in the relevant simulator, for example `uv run scripts/run_emulator.py watch --demo`.
Demo must continue to work without a login or network. For script changes, run the relevant
Python tests too. For documentation-only changes, check commands, paths and links; explain
which setup steps you actually exercised. No release signing key is needed for a PR.

## 3. Commit, push and open the pull request

1. Review `git status --short` and `git diff`. Stage only the files belonging to your change
   with `git add` followed by their paths. Do not stage private captures, crash dumps or credentials.
2. Review `git diff --cached`, then commit and push. If Git asks for your identity, set
   `git config user.name "Your Name"` and `git config user.email "YOUR_VERIFIED_OR_NOREPLY_EMAIL"`
   in this clone first:

   ```text
   git diff --cached --check
   git commit -m "Describe the change"
   git push -u origin HEAD
   ```

   If pushing asks you to sign in or reports permission denied, follow
   [GitHub's authentication guide](https://docs.github.com/en/authentication/keeping-your-account-and-data-secure/about-authentication-to-github)
   and confirm that `origin` points to your fork. Do not put access tokens in remote URLs.

3. On GitHub, open **Compare & pull request** from your fork. Set the **base repository**
   to `GlucoseDAO/glucowatch`, **base** to `main`, and **head** to your fork's branch.
   Give it a title explaining the change. Include:

   - The problem and resulting behavior, with reproduction steps or a linked issue.
   - Tests/builds run, simulator/device names and OS versions, and anything untested.
   - Demo screenshots for a visible UI change. Do not publish real health data.

4. Submit the pull request. Maintainers review it and may request changes. Make follow-up
   commits on the same branch and `git push`; the existing PR updates automatically.
   Keep release tagging and publishing to maintainers.

If a coding assistant wrote part of the change, review it yourself before sending it.
You are responsible for the contribution.

## Reporting a problem

Open an [issue](https://github.com/GlucoseDAO/glucowatch/issues) with the app (watch,
face or phone), version, device/AVD model, OS version, data source, steps, actual result
and expected result. If demo reproduces it, say so. Report physical-device testing
separately from emulator results.

## Keep private information out of contributions

Never include a filled `.env`, passwords, tokens, pairing keys, private source URLs,
health exports or real-data screenshots in a commit, issue or PR. Use synthetic demo data
for public reproductions. Debug APKs can contain credentials compiled from `.env` or the
environment; keep those APKs private. If a credential was exposed, revoke/rotate it first.

## Dependency and release constraints

F-Droid builds the tagged source tree. See [AGENTS.md](AGENTS.md#keep-these-out-of-a-release-tag)
for the complete constraints. In particular:

- Do not add Google Play Services, closed SDKs, tracking or advertising libraries.
- Do not commit JAR/AAR/native libraries or binary model files. Implement bundled forecasts
  as source; user model imports are described in [prediction.md](docs/prediction.md).
- ONNX Runtime Android is at **1.32.0**, with its telemetry taken out in our build; do not raise it without repeating the check;
  see [the upstream notes](docs/upstreams/ONNX_RUNTIME.md).
- Keep approved dependency repositories and do not add toolchain-download plugins.
- Keep Nightscout read-only and demo functional without proprietary services.

## License

The project is [Apache-2.0](LICENSE). Contributions are published under that license.
GlucoWatch and GlucoPhone are not medical devices.
