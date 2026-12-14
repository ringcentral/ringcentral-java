package com.ringcentral;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ringcentral.definitions.GetTokenRequest;
import com.ringcentral.definitions.TokenInfo;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Function;
import okhttp3.Credentials;
import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ClientCredentialsTest {
    private static final String TOKEN_PATH = "/restapi/oauth/token";
    private static final String ACCOUNT_PATH = "/restapi/v2/accounts/~";
    private static final Map<String, String> APP_GRANT = Map.of("grant_type", "client_credentials");

    private final Queue<Function<Request, Response>> exchanges = new ConcurrentLinkedQueue<>();
    private final RestClient client =
            new RestClient(
                    "app-id",
                    "app-secret",
                    new OkHttpClient.Builder()
                            .addInterceptor(chain -> {
                                Request request = chain.request();
                                Function<Request, Response> exchange = exchanges.poll();
                                assertNotNull(
                                        exchange, () -> "Unexpected request: " + request.url());
                                return exchange.apply(request);
                            })
                            .build());

    @AfterEach
    void allExpectedRequestsWereSent() {
        assertTrue(exchanges.isEmpty(), "Some expected HTTP requests were not sent");
    }

    @Test
    void authorizesWithConfiguredAppCredentials() throws Exception {
        expectTokenExchange(APP_GRANT, "{\"access_token\":\"app-token\"}");

        TokenInfo result = client.authorize();

        assertEquals("app-token", result.access_token);
        assertSame(result, client.token);
    }

    @Test
    void renewsTheAppTokenOnConsecutiveRefreshes() throws Exception {
        expectTokenExchange(APP_GRANT, "{\"access_token\":\"initial\"}");
        expectTokenExchange(APP_GRANT, "{\"access_token\":\"second\"}");
        expectAccountRequest("second");
        expectTokenExchange(APP_GRANT, "{\"access_token\":\"third\"}");
        expectAccountRequest("third");
        client.authorize();

        assertEquals("second", client.refresh().access_token);
        assertEquals("{}", client.get(ACCOUNT_PATH).string());
        assertEquals("third", client.refresh().access_token);
        assertEquals("{}", client.get(ACCOUNT_PATH).string());
    }

    @Test
    void renewsTheAppTokenThroughTheOptInTimer() throws Exception {
        expectTokenExchange(APP_GRANT, "{\"access_token\":\"initial\"}");
        expectTokenExchange(APP_GRANT, "{\"access_token\":\"scheduled\"}");
        expectAccountRequest("scheduled");
        client.authorize();
        client.autoRefresh();

        assertTimeoutPreemptively(
                Duration.ofSeconds(5),
                () -> {
                    while (!"scheduled".equals(client.token.access_token)) {
                        Thread.sleep(10);
                    }
                });
        assertEquals("{}", client.get(ACCOUNT_PATH).string());
    }

    @Test
    void refreshesJwtAndAuthorizationCodeTokensThroughTheirRefreshTokens() throws Exception {
        expectTokenExchange(APP_GRANT, "{\"access_token\":\"initial\"}");
        client.authorize();

        expectTokenExchange(
                Map.of(
                        "grant_type",
                        "urn:ietf:params:oauth:grant-type:jwt-bearer",
                        "assertion",
                        "jwt"),
                "{\"access_token\":\"jwt-access\",\"refresh_token\":\"jwt-refresh\"}");
        expectLegacyRefresh("jwt-refresh");
        client.authorize("jwt");
        assertEquals("refreshed", client.refresh().access_token);

        expectTokenExchange(
                Map.of(
                        "grant_type",
                        "authorization_code",
                        "code",
                        "code",
                        "redirect_uri",
                        "http://localhost"),
                "{\"access_token\":\"code-access\",\"refresh_token\":\"code-refresh\"}");
        expectLegacyRefresh("code-refresh");
        client.authorize("code", "http://localhost");
        assertEquals("refreshed", client.refresh().access_token);
    }

    @Test
    void keepsAnExplicitClientCredentialsRequestOnTheExistingRefreshPath() throws Exception {
        expectTokenExchange(APP_GRANT, "{\"access_token\":\"initial\"}");
        client.authorize();
        expectTokenExchange(
                Map.of("grant_type", "client_credentials", "scope", "ReadAccounts"),
                "{\"access_token\":\"custom\",\"refresh_token\":\"caller-refresh\"}");
        expectLegacyRefresh("caller-refresh");

        client.authorize(
                new GetTokenRequest().grant_type("client_credentials").scope("ReadAccounts"));

        assertEquals("refreshed", client.refresh().access_token);
    }

    @Test
    void usesTheExistingRefreshPathForACallerAssignedToken() throws Exception {
        expectTokenExchange(APP_GRANT, "{\"access_token\":\"initial\"}");
        TokenInfo original = client.authorize();
        expectLegacyRefresh("caller-refresh");

        client.token =
                new TokenInfo().access_token(original.access_token).refresh_token("caller-refresh");

        assertEquals("refreshed", client.refresh().access_token);
    }

    @Test
    void keepsTheAppTokenWhenRenewalFails() throws Exception {
        expectTokenExchange(APP_GRANT, "{\"access_token\":\"initial\"}");
        TokenInfo initial = client.authorize();
        expectTokenExchange(APP_GRANT, 400, "{}");
        expectTokenExchange(APP_GRANT, "{\"access_token\":\"renewed\"}");

        assertEquals(400, assertThrows(RestException.class, client::refresh).response.code());
        assertSame(initial, client.token);
        assertEquals("renewed", client.refresh().access_token);
    }

    @Test
    void clearsTheAppTokenAssociationWhenRevoked() throws Exception {
        expectTokenExchange(APP_GRANT, "{\"access_token\":\"initial\"}");
        TokenInfo initial = client.authorize();
        exchanges.add(request -> {
            assertEquals("/restapi/oauth/revoke", request.url().encodedPath());
            return response(request, 200, "{}");
        });
        expectLegacyRefresh("caller-refresh");
        client.revoke();
        assertNull(client.token);

        client.token = initial.refresh_token("caller-refresh");

        assertEquals("refreshed", client.refresh().access_token);
    }

    @Test
    void discardsAnAppTokenRenewalSupersededByRevocation() throws Exception {
        expectTokenExchange(APP_GRANT, "{\"access_token\":\"initial\"}");
        client.authorize();
        expectTokenExchange(APP_GRANT, "{\"access_token\":\"renewed\"}");
        expectRevocation();
        client.httpEventListeners.add((response, request) -> {
            if (TOKEN_PATH.equals(request.url().encodedPath())) {
                assertDoesNotThrow(client::revoke);
            }
        });

        client.refresh();

        assertNull(client.token);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 3600})
    void surfacesUnauthorizedWithNoExtraHttpCalls(long expiresIn) throws Exception {
        expectTokenExchange(
                APP_GRANT, "{\"access_token\":\"initial\",\"expires_in\":" + expiresIn + "}");
        TokenInfo initial = client.authorize();
        String errorBody = "{\"message\":\"Stubbed API rejection\"}";
        expectAccountRequest("initial", 401, errorBody);

        RestException error = assertThrows(RestException.class, () -> client.get(ACCOUNT_PATH));

        assertEquals(401, error.response.code());
        assertEquals(errorBody, error.response.body().string());
        assertSame(initial, client.token);
    }

    private void expectRevocation() {
        exchanges.add(request -> {
            assertEquals("/restapi/oauth/revoke", request.url().encodedPath());
            return response(request, 200, "{}");
        });
    }

    private void expectLegacyRefresh(String refreshToken) {
        expectTokenExchange(
                Map.of("grant_type", "refresh_token", "refresh_token", refreshToken),
                "{\"access_token\":\"refreshed\"}");
    }

    private void expectTokenExchange(Map<String, String> parameters, String body) {
        expectTokenExchange(parameters, 200, body);
    }

    private void expectTokenExchange(Map<String, String> parameters, int status, String body) {
        exchanges.add(request -> {
            assertEquals(TOKEN_PATH, request.url().encodedPath());
            assertEquals("POST", request.method());
            assertEquals(
                    Credentials.basic("app-id", "app-secret"), request.header("Authorization"));
            FormBody form = assertInstanceOf(FormBody.class, request.body());
            assertEquals(parameters.size(), form.size());
            Map<String, String> actual = new HashMap<>();
            for (int i = 0; i < form.size(); i++) {
                actual.put(form.name(i), form.value(i));
            }
            assertEquals(parameters, actual);
            return response(request, status, body);
        });
    }

    private void expectAccountRequest(String bearer) {
        expectAccountRequest(bearer, 200, "{}");
    }

    private void expectAccountRequest(String bearer, int status, String body) {
        exchanges.add(request -> {
            assertEquals(ACCOUNT_PATH, request.url().encodedPath());
            assertEquals("GET", request.method());
            assertEquals("Bearer " + bearer, request.header("Authorization"));
            return response(request, status, body);
        });
    }

    private static Response response(Request request, int code, String body) {
        return new Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("Stubbed response")
                .body(ResponseBody.create(body, null))
                .build();
    }
}
