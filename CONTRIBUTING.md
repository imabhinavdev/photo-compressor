# Contributing to Photo Compressor

Thanks for helping. Bug reports, ideas, documentation fixes and code are all welcome.

## Ground rules

These come from the product spec ([`PROJECT.md`](PROJECT.md)) and are not negotiable:

- **Offline and private.** No internet permission, network code, analytics, tracking, accounts or ads. Don't add any dependency that needs the network.
- **Never harm originals.** An original photo is changed only when the user has explicitly asked for it and a verified replacement exists.
- **Be honest with users.** Never call lossy output lossless, never claim identical quality, and never report a target size as met when it wasn't.
- **Free, with no limits.** No paywalls, caps or premium tiers.

## Reporting a bug

Open an [issue](https://github.com/imabhinavdev/photo-compressor/issues) and include:

- the app version (from the release name, e.g. v1.0.3);
- your device model and Android version;
- the steps to reproduce, what you expected, and what happened;
- the image format involved (JPEG, PNG, WebP or HEIC) and, if you can share it, a sample image.

Please **don't attach personal photos** you wouldn't want to be public.

## Suggesting a feature

Open an issue describing the problem you want solved before you write code. That way we can agree on the approach first, especially for anything that touches compression quality or file safety.

## Development setup

1. Install Android Studio (or JDK 17+ and the Android SDK, API 36).
2. Fork the repository and clone your fork.
3. Build and test:

   ```bash
   ./gradlew assembleDebug
   ./gradlew testDebugUnitTest
   ```

4. Read [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md). It explains the module layout and the contract files (`model/`, `*Api.kt`) whose shape shouldn't change without discussion.

### Release hooks

Maintainers use git hooks that bump the version, build the APK, and publish a GitHub Release on every commit to `master`/`main` (see the README). **Contributors don't need them.** Work on a feature branch, where the hooks do nothing, or simply don't install them. Please don't edit `version.properties` in your pull request.

## Making a pull request

1. Create a branch from `master`, for example `fix/png-alpha` or `feat/avif-output`.
2. Keep each change focused. Unrelated changes belong in separate pull requests.
3. Follow the existing style: Kotlin official code style, Compose for UI, and all heavy work off the main thread.
4. Add or update unit tests. Pure logic in `engine/codec` should always be covered by JVM tests.
5. Put user-facing text in string resources (the module's own strings file, such as `res/values/strings_jobs.xml`), and keep it plain and non-technical.
6. Make sure `./gradlew assembleRelease testDebugUnitTest` passes.
7. Open the pull request and describe what changed, why, and how you tested it. Screenshots help for UI changes.

## License of contributions

This project is licensed under the [Apache License 2.0](LICENSE). By submitting a contribution, you agree that it is licensed under the same terms (Apache 2.0, Section 5), and that you have the right to submit it.

If you reuse this project's code elsewhere, keep the copyright notice and include the attribution in [NOTICE](NOTICE). See the README's *License and credit* section.

## Code of conduct

Be kind, assume good intent, and keep the discussion about the work. Harassment or personal attacks lead to removal from the project.

## Contact

Maintainer: Abhinav Singh (abhinavas430@gmail.com). For anything that shouldn't be public, such as a security issue, please email instead of opening an issue.
