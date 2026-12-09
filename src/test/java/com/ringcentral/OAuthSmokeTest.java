package com.ringcentral;

import com.ringcentral.definitions.AccountInfo;
import com.ringcentral.definitions.AuthorizeRequest;
import com.ringcentral.definitions.TokenInfo;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;

/** Live smoke tests run through the oauthSmokeTest Gradle task. */
public final class OAuthSmokeTest {
    private static final String CLIENT_CREDENTIALS = "client-credentials";
    private static final String AUTHORIZATION_CODE = "authorization-code";
    private static final String JWT = "jwt";
    private static final String TEST_RENEWAL = "--test-renewal";
    private static final String TEST_401_RETRY = "--test-401-retry";
    private static final String DEFAULT_REDIRECT_URI = "http://localhost:5000/oauth2callback";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private OAuthSmokeTest() {}

    public static void main(String[] args) {
        if (args.length < 1
                || args.length > 2
                || !List.of(CLIENT_CREDENTIALS, AUTHORIZATION_CODE, JWT).contains(args[0])
                || (args.length == 2 && !List.of(TEST_RENEWAL, TEST_401_RETRY).contains(args[1]))) {
            throw new IllegalArgumentException(
                    "Use --args='<client-credentials|authorization-code|jwt>"
                            + " [--test-renewal|--test-401-retry]'.");
        }

        String flow = args[0];
        String check = args.length == 2 ? args[1] : "";
        if (TEST_401_RETRY.equals(check) && !CLIENT_CREDENTIALS.equals(flow)) {
            throw new IllegalArgumentException("--test-401-retry requires client-credentials.");
        }
        RestClient client =
                new RestClient(
                        requiredSetting("RINGCENTRAL_CLIENT_ID"),
                        requiredSetting("RINGCENTRAL_CLIENT_SECRET"),
                        requiredSetting("RINGCENTRAL_SERVER_URL"));
        String jwt = JWT.equals(flow) ? requiredSetting("RINGCENTRAL_JWT_TOKEN") : null;
        String operation = flow + " authorization";
        try {
            switch (flow) {
                case CLIENT_CREDENTIALS:
                    client.authorize();
                    break;
                case AUTHORIZATION_CODE:
                    authorizeWithBrowser(client);
                    break;
                case JWT:
                    client.authorize(jwt);
                    break;
                default:
                    throw new AssertionError("Unknown OAuth flow");
            }
            TokenInfo original = client.token;
            verifyAccessToken(original);

            operation = "Account lookup";
            String accountId = readAccountId(client);
            System.out.println(
                    flow + " authorization succeeded. Account lookup returned an account ID.");

            if (TEST_RENEWAL.equals(check)) {
                operation = flow + " token renewal";
                verifyRenewal(client, flow, original, accountId);
                System.out.println(
                        operation + " succeeded. Account lookup returned the same account ID.");
            } else if (TEST_401_RETRY.equals(check)) {
                operation = flow + " HTTP 401 retry";
                verifyUnauthorizedRetry(client, original, accountId);
                System.out.println(
                        operation
                                + " succeeded. Account HTTP 401, token HTTP 200, account HTTP 200."
                                + " The account ID matched.");
            }
        } catch (RestException error) {
            // RestException can include the authorization header and token request body.
            throw new IllegalStateException(
                    operation + " failed (HTTP " + error.response.code() + ").");
        } catch (TimeoutException error) {
            throw new IllegalStateException("Timed out waiting for the authorization callback.");
        } catch (SmokeFailure error) {
            throw new IllegalStateException(operation + " failed. " + error.getMessage());
        } catch (Exception error) {
            throw new IllegalStateException(
                    operation + " failed (" + error.getClass().getSimpleName() + ").");
        }
    }

    private static void verifyRenewal(
            RestClient client, String flow, TokenInfo original, String accountId)
            throws IOException, RestException, SmokeFailure {
        AtomicInteger tokenExchanges = new AtomicInteger();
        client.httpEventListeners.add(
                (response, request) -> {
                    if (isTokenExchange(request)) {
                        tokenExchanges.incrementAndGet();
                    }
                });
        if (CLIENT_CREDENTIALS.equals(flow)) {
            original.expires_in = 0L;
        } else {
            if (original.refresh_token == null || original.refresh_token.isBlank()) {
                throw new SmokeFailure(
                        "This check requires a refresh token from the initial authorization.");
            }
            client.refresh();
        }
        String renewedAccountId = readAccountId(client);
        verifyAccessToken(client.token);
        if (tokenExchanges.get() != 1
                || client.token == original
                || !accountId.equals(renewedAccountId)) {
            throw new SmokeFailure("Expected one token exchange and the same account ID.");
        }
    }

    private static void verifyUnauthorizedRetry(
            RestClient client, TokenInfo original, String accountId)
            throws IOException, RestException, SmokeFailure {
        String accountPath = client.restapi().v2().accounts().path();
        List<String> responses = new ArrayList<>();
        client.httpClient =
                client.httpClient
                        .newBuilder()
                        .addInterceptor(
                                chain -> {
                                    Request request = chain.request();
                                    boolean accountLookup =
                                            "GET".equals(request.method())
                                                    && request.url()
                                                            .encodedPath()
                                                            .endsWith(accountPath);
                                    if (accountLookup) {
                                        String currentBearer =
                                                "Bearer " + client.token.access_token;
                                        if (!currentBearer.equals(
                                                request.header("Authorization"))) {
                                            responses.add(
                                                    "unexpected account authorization header");
                                        }
                                        if (responses.isEmpty()) {
                                            request =
                                                    request.newBuilder()
                                                            .header(
                                                                    "Authorization",
                                                                    "Bearer invalid-smoke-test-token")
                                                            .build();
                                        }
                                    }
                                    Response response = chain.proceed(request);
                                    if (accountLookup) {
                                        responses.add("account HTTP " + response.code());
                                    } else if (isTokenExchange(request)) {
                                        responses.add("token HTTP " + response.code());
                                    }
                                    return response;
                                })
                        .build();

        String retriedAccountId = readAccountId(client);
        List<String> expected = List.of("account HTTP 401", "token HTTP 200", "account HTTP 200");
        if (!responses.equals(expected)) {
            throw new SmokeFailure("Expected " + expected + ". Received " + responses + ".");
        }
        verifyAccessToken(client.token);
        if (client.token == original || !accountId.equals(retriedAccountId)) {
            throw new SmokeFailure("Expected a renewed token and the same account ID.");
        }
    }

    private static boolean isTokenExchange(Request request) {
        return "POST".equals(request.method())
                && request.url().encodedPath().endsWith("/restapi/oauth/token");
    }

    private static String readAccountId(RestClient client)
            throws IOException, RestException, SmokeFailure {
        AccountInfo account = client.restapi().v2().accounts().get();
        if (account == null || account.id == null || account.id.isBlank()) {
            throw new SmokeFailure("The account response did not contain an account ID.");
        }
        return account.id;
    }

    private static void verifyAccessToken(TokenInfo token) throws SmokeFailure {
        if (token == null || token.access_token == null || token.access_token.isBlank()) {
            throw new SmokeFailure("The token response did not contain an access token.");
        }
    }

    private static String requiredSetting(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Export " + name + " for the app you are testing.");
        }
        return value;
    }

    private static void authorizeWithBrowser(RestClient client) throws Exception {
        String redirectUri =
                System.getenv().getOrDefault("RINGCENTRAL_REDIRECT_URI", DEFAULT_REDIRECT_URI);
        URI callback;
        try {
            callback = URI.create(redirectUri);
        } catch (IllegalArgumentException error) {
            throw invalidRedirectUri();
        }
        if (!"http".equals(callback.getScheme())
                || !("localhost".equals(callback.getHost())
                        || "127.0.0.1".equals(callback.getHost()))
                || callback.getPort() <= 0
                || callback.getPort() > 65535
                || callback.getUserInfo() != null
                || callback.getRawQuery() != null
                || callback.getRawFragment() != null) {
            throw invalidRedirectUri();
        }
        String state = randomUrlToken();
        String verifier = randomUrlToken();
        String challenge =
                ENCODER.encodeToString(
                        MessageDigest.getInstance("SHA-256")
                                .digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        String loginUrl =
                client.authorizeUri(
                        new AuthorizeRequest()
                                .redirect_uri(redirectUri)
                                .state(state)
                                .code_challenge(challenge)
                                .code_challenge_method("S256"));

        String path = callback.getPath().isEmpty() ? "/" : callback.getPath();
        CompletableFuture<String> code = new CompletableFuture<>();
        HttpServer server;
        try {
            server =
                    HttpServer.create(
                            new InetSocketAddress(callback.getHost(), callback.getPort()), 0);
        } catch (IOException error) {
            throw new SmokeFailure(
                    "Could not start the authorization callback on port "
                            + callback.getPort()
                            + ".");
        }
        String authorizationCode;
        try {
            server.createContext("/", exchange -> handleCallback(exchange, path, state, code));
            server.start();
            System.out.println("Open this URL in your browser and authorize the app.");
            System.out.println(loginUrl);
            System.out.flush();
            authorizationCode = code.get(5, TimeUnit.MINUTES);
        } finally {
            server.stop(0);
        }
        if (authorizationCode.isEmpty()) {
            throw new SmokeFailure("The callback did not return an authorization code.");
        }
        client.authorize(authorizationCode, redirectUri, verifier);
    }

    private static SmokeFailure invalidRedirectUri() {
        return new SmokeFailure(
                "Set RINGCENTRAL_REDIRECT_URI to a registered HTTP loopback URL with a port. "
                        + "For example, use "
                        + DEFAULT_REDIRECT_URI
                        + ".");
    }

    private static String randomUrlToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }

    private static void handleCallback(
            HttpExchange exchange, String path, String state, CompletableFuture<String> code)
            throws IOException {
        try {
            URI target = exchange.getRequestURI();
            if (!"GET".equals(exchange.getRequestMethod())
                    || target.isAbsolute()
                    || !path.equals(target.getPath())) {
                reply(exchange, 404, "Callback not found.");
                return;
            }
            HttpUrl callback = HttpUrl.parse("http://localhost" + target);
            if (callback == null
                    || !List.of(state).equals(callback.queryParameterValues("state"))) {
                reply(
                        exchange,
                        400,
                        "OAuth state did not match. Use the URL printed in the terminal.");
                return;
            }
            List<String> codes = callback.queryParameterValues("code");
            String result = codes.size() == 1 ? codes.get(0) : null;
            if (callback.queryParameterNames().contains("error")
                    || result == null
                    || result.isBlank()) {
                reply(
                        exchange,
                        400,
                        "Authorization failed. See the terminal for the smoke test result.");
                code.complete("");
                return;
            }
            reply(
                    exchange,
                    200,
                    "Authorization received. Return to the terminal for the smoke test result.");
            code.complete(result);
        } finally {
            exchange.close();
        }
    }

    private static void reply(HttpExchange exchange, int status, String message)
            throws IOException {
        byte[] body = message.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.getResponseBody().close();
    }

    private static final class SmokeFailure extends Exception {
        SmokeFailure(String message) {
            super(message);
        }
    }
}
