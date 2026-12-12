# Publishing a version

Betas (`1.9.1-beta1`) and official versions (`1.9.1`) go through the same steps and the same workflow,
**Publish beta** (`.github/workflows/beta-release.yml`). Nothing reaches the cars before the owner approves it on GitHub.

What differs: an official version (no `-` in its name) writes only errors to MG4Dash's log on the car's memory by
default; betas and local `-dev` builds keep the whole log. *Settings → System → Whole MG4Dash log* brings the whole
log back on an official version, to reproduce a problem for a ticket (the user's choice is kept). SAIC's own debug log
is a separate setting.

## 1. Review

- An independent review of the whole diff since the last release (`git diff v<last>..main`), by someone (or a
  session) that did not write it. Findings are fixed or explicitly accepted before going on.
- Notes written in English, with the translations in `<details><summary>Français</summary>` blocks as in the
  earlier releases. For an official version, start from the beta sections of `CHANGELOG.md` since the last one.

## 2. Dry run

Run **Publish beta** with the version, the notes, the exact commit of main (*commit*: `git rev-parse origin/main`) and
*dry run* ticked (the default). It runs everything a publication does (tests, lint, R8 smoke test, signature) and
keeps the signed APK as the `release` artifact of the run, without any draft, push or publication.

## 3. Test the APK GitHub signed

Download the `release` artifact of the dry run and install `MG4Dash-<version>.apk` on the car
(`scripts/install-car.ps1`), parked and out of Maintenance mode. Local builds are named `<version>-dev`
(`dist/MG4Dash-<version>-dev.apk`) and are for development only: the updater still offers them the real version.

## 4. The owner's written go

The owner says in writing that this version, with these notes, can go out.

## 5. Publish

Run **Publish beta** again with the same version, notes and commit, *dry run* unticked.

- The **build** job stops at once if main is no longer at the commit given. It prepares the version commit
  (versionCode + 1, the section of `CHANGELOG.md`, and for an official version the "Latest stable version" lines
  of both READMEs) without pushing it, builds, tests and signs, then puts the release up as a **draft**, invisible
  to the cars.
- The **publish** job waits for approval in the `publish` environment: the owner opens the run on GitHub and clicks
  *Review deployments* › *Approve*. It then pushes the version commit to main, makes the release visible on it
  (official versions become *Latest*), and for an official version comments "Fixed in <version>: <link>" on the open
  issues labelled `in-beta`. The owner closes them.
- Only one run at a time. Nothing is pushed or tagged before the approval: a failed or refused run leaves at most a
  draft, which the next run replaces. If main moves during the approval, nothing is published: run again.
- Afterwards, **Housekeeping** keeps the 5 latest betas.

## 6. If something is wrong

Do not delete or replace a published APK: the cars may already have it. Fix on main and publish a quick fix,
`x.y.1` (or the next beta), through the same steps; for an urgent fix the dry run and the car test may be one.
