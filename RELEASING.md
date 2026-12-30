# Releasing

Merge to `main`, and the release follows by itself. Nobody tags, picks a version or writes a version pull request.

When CI ends on `main`, `.github/workflows/next-release.yml` takes the newest commit whose CI run passed. If something apps get has changed since the last release (the two libraries' sources, or the build files their Maven files are made from), it tags that commit and starts `.github/workflows/release.yml` on the tag. A change to the docs, a test, the sample or the vendored specs alone releases nothing.

- **The version** comes from the change. Public API that is new or different makes a minor version, and anything else a patch. For a change that breaks apps without changing the API, start the pull request's title with `Breaking:`, which makes a minor version while the kit is 0.x and a major one from 1.0.
- **The notes** list the titles of the pull requests that reach apps, so write a title an app's author understands. When an app has to do something, add it to the release's notes on GitHub once it is out.
- **CI is the proof.** Its `emulator` job is the proof on Android: the X-ray on an Android 17 emulator (what AppFunctions Android indexed, the buttons on screen, an agent's call through the same handler a person presses, the consequential action's confirmation and the person-only refusal), and pictures of each screen. The `build` job proves core's claims for every component and checks the snapshots in light, dark, increased contrast and 200% text.

The Release workflow runs the tests, builds the Maven files for `bot.ouro.ui:ouro-actions`, `bot.ouro.ui:ouro-hx`, `bot.ouro.ui:ouro-app` and `bot.ouro.ui:ouro-feel`, and creates the release with them attached. Its `central` job signs those files and publishes them to Maven Central (below), and its `readme` job then moves the README's install lines through a pull request that merges itself. It also publishes every release's Maven files to GitHub Pages as one Maven repository, in its own jobs, so a failed deploy reruns alone. To rebuild and deploy the site by hand, run the Release workflow on `main` from the Actions tab:

```kotlin
repositories { maven { url = uri("https://ourostack.github.io/ouro-ui-android/maven") } }
dependencies { implementation("bot.ouro.ui:ouro-hx:X.Y.Z") }
```

## When one doesn't go out

An issue titled "An Ouro UI for Android release didn't go out by itself" says why and what to run. It closes when a release goes out. A release that fails before it is published takes its tag back and is tried again when CI next ends on `main`, or within six hours. To look now, run `gh workflow run next-release.yml`.

## What a release can't prove

The maintainer has no Android device. A release is checked on the CI emulator only, and its notes say so. If you
have a device and find a difference, open an issue; that's exactly the help we're looking for.

## Maven Central

The `central` job in `release.yml` downloads the Maven files the release attached, and `scripts/central-bundle.sh`
adds a placeholder javadoc jar (the kit is Kotlin, documented in the README), an `.asc` signature and `.md5` and `.sha1`
checksums for every file. `scripts/central-publish.sh` uploads that bundle to the
[Central Portal](https://central.sonatype.com/api-doc) with `publishingType=AUTOMATIC` and waits until Central says
`PUBLISHED`. A version Central already has is skipped, so rerunning the job is safe. CI's `build` job builds the same
bundle with a throwaway key on every pull request and checks every signature, checksum and required POM field.

What it needs, all in place:

- **The namespace.** `bot.ouro` is registered on the Central Portal account that signs in with GitHub as
  `arimendelow`. Central verifies it with a DNS TXT record on `ouro.bot` holding the verification key the Portal shows
  under Namespaces; `bot.ouro.ui` is inside it. Until it shows **Verified**, uploads are refused and the `central` job
  fails, so verify it before the first tag after this change.
- **Secrets** on this repository: `MAVEN_CENTRAL_USERNAME` and `MAVEN_CENTRAL_PASSWORD` (a Portal user token named
  `ouro-ui-android release`, no expiry; revoke and replace it at https://central.sonatype.com/usertoken), and
  `GPG_PRIVATE_KEY` and `GPG_PASSPHRASE` (the release signing key, Ed25519, no expiry). Its public half is
  [docs/signing-key.asc](docs/signing-key.asc), published on keyserver.ubuntu.com, where Central looks it up. The
  token and the key are also in the maintainer's macOS keychain.
