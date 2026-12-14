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

Update version numbers in `build.gradle`.

```
./gradlew publish
```

Go to https://s01.oss.sonatype.org/#stagingRepositories

Login, "Close" and "Release" the SDK.

## New way to release a new version

Update version numbers in `build.gradle`.

```
rm -rf ./build/staging-deploy
./gradlew publish
cd ./build/staging-deploy
zip -r bundle.zip com/
```

Upload bundle.zip to https://central.sonatype.com/publishing

After validation, don't forget to click the "Publish" button.


## Code format and lint

Use JDK 21 for Spotless and Checkstyle. Run the formatting and lint checks independently of the test suite.

```sh
./gradlew spotlessCheck checkstyleMain checkstyleTest
```

Apply formatting with `./gradlew spotlessApply`.
