## Test

Use JDK 17 to run the JUnit Jupiter tests. The full suite includes live RingCentral integration tests and requires the
configured integration test environment.

Run `SpecialServerTest` for a quick local check.

```sh
./gradlew test --tests com.ringcentral.SpecialServerTest
```

Repeat `--tests` to select multiple classes or methods. This command runs a local test and the live dictionary tests.

```sh
./gradlew test --tests com.ringcentral.SpecialServerTest --tests com.ringcentral.DictionaryTest
```

Use a dry run to discover the full suite without executing test methods.

```sh
./gradlew test --test-dry-run
```

In the configured integration test environment, run the full suite with `./gradlew test`.

## Auto generate models

All the files inside `src/main/java/com/ringcentral/definitions/` and
`src/main/java/com/ringcentral/paths/` are auto-generated.

The generated code is formatted by IntelliJ IDEA.

## Release a new version

Set these GitHub Actions repository secrets before the first automated release:

- `CENTRAL_TOKEN_USERNAME` and `CENTRAL_TOKEN_PASSWORD` contain a Sonatype Central Portal user token with publishing access to `com.ringcentral`.
- `MAVEN_SIGNING_KEY` contains the ASCII-armored OpenPGP private signing key. Set `MAVEN_SIGNING_PASSWORD` to its passphrase if the key is protected. Maven Central uses the corresponding public key from a [supported keyserver](https://central.sonatype.org/publish/requirements/gpg/#distributing-your-public-key).

Update the version in `build.gradle` and land the version bump on `main`. Wait for CI, then push a tag such as `3.5.0` on that commit. The tag must match the Gradle version exactly.

The **Publish Maven Central release** workflow tests the tagged commit, signs the bundle, submits it to Sonatype, and queues a draft GitHub release. Its log contains the deployment ID for [Central Portal](https://central.sonatype.com/publishing/deployments).

The **Finalize published Maven Central releases** workflow checks pending drafts every 30 minutes. It verifies the published JAR and POM against the submitted build, checks dependency resolution, and publishes the GitHub release. You can also run this workflow manually once Maven Central serves the new version.

For local staging with the configured Gradle signing key, run `./gradlew publishMavenJavaPublicationToLocalStagingRepository`. The files are written to `build/staging-deploy`.


## Code format and lint

Use JDK 21 for Spotless and Checkstyle. Run the formatting and lint checks independently of the test suite.

```sh
./gradlew spotlessCheck checkstyleMain checkstyleTest
```

Apply formatting with `./gradlew spotlessApply`.
