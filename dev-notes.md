## Test

```
./gradlew test
```

Test a specific test case:

```
./gradlew test --tests com.ringcentral.OkHttpClientTest
```

## Live OAuth smoke tests

Set `RINGCENTRAL_SERVER_URL`, `RINGCENTRAL_CLIENT_ID`, and `RINGCENTRAL_CLIENT_SECRET` for an app
configured for the grant you are testing. Put them in a local `.env` file or export them from your
shell. If you use `.env`, load it from the repo root before running Gradle.

```sh
set -a
source ./.env
set +a
```

The app needs `ReadAccounts` access for
`GET /restapi/v2/accounts/~`. Each smoke test checks that authorization returns an access token and
the account lookup returns an account ID.

```sh
./gradlew oauthSmokeTest --args='client-credentials'
./gradlew oauthSmokeTest --args='authorization-code'
./gradlew oauthSmokeTest --args='jwt'
```

For authorization code, register `http://localhost:5000/oauth2callback` on the app or set
`RINGCENTRAL_REDIRECT_URI` to another registered HTTP loopback URL with a port. Open the URL printed
by the test and complete sign-in and consent within five minutes. The test uses PKCE and checks the
callback state. For JWT, also export `RINGCENTRAL_JWT_TOKEN` for the app.

Add `--test-renewal` after the flow name inside `--args` to verify one renewal and the same account ID.
The client credentials test simulates local expiry. JWT and authorization code call `refresh()` and
require a refresh token from the initial exchange.

To exercise the client credentials HTTP 401 retry, run this with the same app credentials.

```sh
./gradlew oauthSmokeTest --args='client-credentials --test-401-retry'
```

The test first verifies a successful account lookup. It then sends an invalid bearer token on the
next lookup to get a real HTTP 401. It checks that the SDK exchanges credentials once, retries the
lookup once, and receives the same account ID. The test leaves the original token's expiry alone.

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


## Code format/lint

```
./gradlew spotlessApply check
```
