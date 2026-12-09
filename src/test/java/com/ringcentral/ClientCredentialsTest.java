package com.ringcentral;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.ringcentral.definitions.GetTokenRequest;
import com.ringcentral.definitions.TokenInfo;
import java.io.IOException;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import okhttp3.Credentials;
import okhttp3.FormBody;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSink;
import org.junit.After;
import org.junit.Test;

public class ClientCredentialsTest {
    private static final String CLIENT_CREDENTIALS = "client_credentials";
    private static final String JWT = "urn:ietf:params:oauth:grant-type:jwt-bearer";
    private static final String ACCOUNT_PATH = "/restapi/v2/accounts/~";
    private final Queue<Function<Request, Response>> requests = new ConcurrentLinkedQueue<>();
    private final RestClient client =
            new RestClient(
                    "app-id",
                    "app-secret",
                    new OkHttpClient.Builder()
                            .addInterceptor(
                                    chain -> {
                                        Function<Request, Response> response = requests.poll();
                                        assertNotNull("Unexpected HTTP request", response);
                                        return response.apply(chain.request());
                                    })
                            .build());

    @After
    public void verifyRequests() {
        assertTrue("Some expected requests were not sent", requests.isEmpty());
    }

    @Test
    public void authorizesAndRenewsOnExpiry() throws Exception {
        expectClientToken("first");
        expectAccount("first", 200);
        expectClientToken("second");
        expectAccount("second", 200);

        TokenInfo initial = client.authorize();
        assertNull(initial.refresh_token);
        assertEquals("account", client.restapi().v2().accounts().get().id);
        initial.expires_in = 0L;
        assertEquals("account", client.restapi().v2().accounts().get().id);
        assertNotSame(initial, client.token);
    }

    @Test
    public void explicitRefreshRetainsClientCredentialsOptions() throws Exception {
        for (String accessToken : new String[] {"first", "second"}) {
            expectToken(
                    CLIENT_CREDENTIALS,
                    200,
                    tokenJson(accessToken),
                    form -> {
                        assertEquals(4, form.size());
                        assertEquals("ReadAccounts", field(form, "scope"));
                        assertEquals("my-endpoint", field(form, "endpoint_id"));
                        assertEquals("1200", field(form, "access_token_ttl"));
                    });
        }

        GetTokenRequest request =
                new GetTokenRequest()
                        .grant_type(CLIENT_CREDENTIALS)
                        .scope("ReadAccounts")
                        .endpoint_id("my-endpoint")
                        .access_token_ttl(1200L);
        client.authorize(request);
        request.scope("changed-after-authorization");
        assertEquals("second", client.refresh().access_token);
    }

    @Test
    public void retriesUnauthorizedOnlyOnce() throws Exception {
        expectClientToken("first");
        expectAccount("first", 401);
        expectClientToken("second");
        expectAccount("second", 401);
        expectClientToken("third");
        expectAccount("third", 200);

        client.authorize();
        RestException error =
                assertThrows(RestException.class, () -> client.restapi().v2().accounts().get());
        assertEquals(401, error.response.code());
        error.response.close();
        assertEquals("account", client.restapi().v2().accounts().get().id);
    }

    @Test
    public void concurrentUnauthorizedRequestsShareOneTokenRenewal() throws Exception {
        CountDownLatch originalRequests = new CountDownLatch(2);
        Runnable waitForBothOriginalRequests =
                () -> {
                    originalRequests.countDown();
                    try {
                        assertTrue(
                                "Both requests must use the original token before receiving a 401",
                                originalRequests.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException error) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(
                                "Interrupted while waiting for both requests", error);
                    }
                };

        expectClientToken("first");
        expectAccount("first", 401, waitForBothOriginalRequests);
        expectAccount("first", 401, waitForBothOriginalRequests);
        expectClientToken("second");
        expectAccount("second", 200);
        expectAccount("second", 200);

        client.authorize();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<String> first = executor.submit(() -> client.restapi().v2().accounts().get().id);
            Future<String> second =
                    executor.submit(() -> client.restapi().v2().accounts().get().id);
            assertEquals("account", first.get(10, TimeUnit.SECONDS));
            assertEquals("account", second.get(10, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void doesNotReplayAOneShotBodyAfterUnauthorized() throws Exception {
        expectClientToken("first");
        expect(
                request -> {
                    assertEquals("POST", request.method());
                    assertEquals("Bearer first", request.header("Authorization"));
                },
                401,
                "{}");
        expectClientToken("second");
        expectAccount("second", 200);
        RequestBody body =
                new RequestBody() {
                    @Override
                    public MediaType contentType() {
                        return null;
                    }

                    @Override
                    public boolean isOneShot() {
                        return true;
                    }

                    @Override
                    public void writeTo(BufferedSink sink) {
                        throw new AssertionError(
                                "Error formatting must not consume a one-shot body");
                    }
                };

        client.authorize();
        RestException error =
                assertThrows(
                        RestException.class,
                        () -> client.requestRaw(HttpMethod.POST, ACCOUNT_PATH, null, body));
        assertEquals(401, error.response.code());
        error.response.close();
        assertEquals("account", client.restapi().v2().accounts().get().id);
    }

    @Test
    public void retriesRenewalAfterAnInvalidTokenResponse() throws Exception {
        expectClientToken("first");
        expectToken(CLIENT_CREDENTIALS, 200, "{}", form -> assertEquals(1, form.size()));
        expectClientToken("second");
        expectAccount("second", 200);

        TokenInfo initial = client.authorize();
        initial.expires_in = 0L;
        assertThrows(IOException.class, () -> client.restapi().v2().accounts().get());
        assertSame(initial, client.token);
        assertEquals("account", client.restapi().v2().accounts().get().id);
    }

    @Test
    public void rejectsMissingCredentialsBeforeSendingARequest() {
        client.clientSecret = " ";
        assertThrows(IllegalArgumentException.class, client::authorize);
    }

    @Test
    public void switchingToJwtUsesItsRefreshToken() throws Exception {
        expectClientToken("app");
        expectToken(
                JWT,
                200,
                "{\"access_token\":\"user\",\"refresh_token\":\"refresh\"}",
                form -> assertEquals("my-jwt", field(form, "assertion")));
        expectToken(
                "refresh_token",
                200,
                tokenJson("refreshed"),
                form -> assertEquals("refresh", field(form, "refresh_token")));
        expectAccount("refreshed", 401);

        client.authorize();
        client.authorize("my-jwt");
        assertEquals("refreshed", client.refresh().access_token);
        RestException error =
                assertThrows(RestException.class, () -> client.restapi().v2().accounts().get());
        assertEquals(401, error.response.code());
        error.response.close();
    }

    @Test
    public void replacingPublicTokenUsesItsRefreshToken() throws Exception {
        expectClientToken("app");
        expectToken(
                "refresh_token",
                200,
                tokenJson("refreshed"),
                form -> assertEquals("external-refresh", field(form, "refresh_token")));

        client.authorize();
        client.token = new TokenInfo().access_token("external").refresh_token("external-refresh");
        assertEquals("refreshed", client.refresh().access_token);
    }

    private void expectClientToken(String accessToken) {
        expectToken(
                CLIENT_CREDENTIALS,
                200,
                tokenJson(accessToken),
                form -> assertEquals(1, form.size()));
    }

    private void expectAccount(String accessToken, int status) {
        expectAccount(accessToken, status, () -> {});
    }

    private void expectAccount(String accessToken, int status, Runnable onRequest) {
        expect(
                request -> {
                    assertEquals("GET", request.method());
                    assertEquals(ACCOUNT_PATH, request.url().encodedPath());
                    assertEquals("Bearer " + accessToken, request.header("Authorization"));
                    onRequest.run();
                },
                status,
                "{\"id\":\"account\"}");
    }

    private void expectToken(String grant, int status, String body, Consumer<FormBody> check) {
        expect(
                request -> {
                    assertEquals("POST", request.method());
                    assertEquals("/restapi/oauth/token", request.url().encodedPath());
                    assertEquals(
                            Credentials.basic("app-id", "app-secret"),
                            request.header("Authorization"));
                    FormBody form = (FormBody) request.body();
                    assertEquals(
                            "application/x-www-form-urlencoded", form.contentType().toString());
                    assertEquals(grant, field(form, "grant_type"));
                    check.accept(form);
                },
                status,
                body);
    }

    private void expect(Consumer<Request> check, int status, String body) {
        requests.add(
                request -> {
                    check.accept(request);
                    return new Response.Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_1_1)
                            .code(status)
                            .message("Test response")
                            .body(ResponseBody.create(body, MediaType.get("application/json")))
                            .build();
                });
    }

    private static String tokenJson(String accessToken) {
        return "{\"access_token\":\""
                + accessToken
                + "\",\"expires_in\":3600,\"token_type\":\"bearer\"}";
    }

    private static String field(FormBody form, String name) {
        for (int i = 0; i < form.size(); i++) {
            if (name.equals(form.name(i))) {
                return form.value(i);
            }
        }
        throw new AssertionError("Missing form field " + name);
    }
}
