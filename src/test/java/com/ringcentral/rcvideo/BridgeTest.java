package com.ringcentral.rcvideo;

import com.ringcentral.ConstantContent;
import com.ringcentral.RestClient;
import com.ringcentral.RestException;
import com.ringcentral.definitions.BridgeResponse;
import java.io.IOException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class BridgeTest {
    private RestClient rc;

    @BeforeEach
    public void setUp() throws RestException, IOException {
        rc =
                new RestClient(
                        System.getenv("RINGCENTRAL_CLIENT_ID"),
                        System.getenv("RINGCENTRAL_CLIENT_SECRET"),
                        System.getenv("RINGCENTRAL_SERVER_URL"));
        rc.authorize(System.getenv("RINGCENTRAL_JWT_TOKEN"));
    }

    @AfterEach
    public void revokeAccessToken() throws RestException, IOException {
        rc.revoke();
    }

    @Test
    public void testCreateBridge() throws RestException, IOException {
        BridgeResponse bridgeResponse =
                rc.rcvideo()
                        .v2()
                        .account("~")
                        .extension("~")
                        .bridges()
                        .post(ConstantContent.createBridgeRequest());
        Assertions.assertEquals(bridgeResponse.name, "RC Video Test");
        Assertions.assertEquals(bridgeResponse.type, "Instant");
        Assertions.assertNotNull(bridgeResponse.id);
        String deletedResponse = rc.rcvideo().v2().bridges(bridgeResponse.id).delete();
        Assertions.assertEquals("", deletedResponse);
    }

    @Test
    public void testFindBridgeByBridgeId() throws RestException, IOException {
        BridgeResponse bridgeResponse =
                rc.rcvideo()
                        .v2()
                        .account("~")
                        .extension("~")
                        .bridges()
                        .post(ConstantContent.createBridgeRequest());
        BridgeResponse bridgeResponseByGet = rc.rcvideo().v2().bridges(bridgeResponse.id).get();
        Assertions.assertEquals(bridgeResponse.name, bridgeResponseByGet.name);
        Assertions.assertEquals(bridgeResponse.type, bridgeResponseByGet.type);
        String deletedResponse = rc.rcvideo().v2().bridges(bridgeResponse.id).delete();
        Assertions.assertEquals("", deletedResponse);
    }

    @Test
    public void testDeleteBridgeByBridgeId() throws RestException, IOException {
        BridgeResponse bridgeResponse =
                rc.rcvideo()
                        .v2()
                        .account("~")
                        .extension("~")
                        .bridges()
                        .post(ConstantContent.createBridgeRequest());
        String deleteBridge = rc.rcvideo().v2().bridges(bridgeResponse.id).delete();
        Assertions.assertEquals("", deleteBridge);
    }

    @Test
    public void testUpdateBridge() throws RestException, IOException {
        BridgeResponse bridgeResponse =
                rc.rcvideo()
                        .v2()
                        .account("~")
                        .extension("~")
                        .bridges()
                        .post(ConstantContent.createBridgeRequest());
        BridgeResponse updatedBridgeResponse =
                rc.rcvideo()
                        .v2()
                        .bridges(bridgeResponse.id)
                        .patch(ConstantContent.updateBridgeRequest());
        Assertions.assertEquals("Update RC Video Test", updatedBridgeResponse.name);
        String deletedResponse = rc.rcvideo().v2().bridges(bridgeResponse.id).delete();
        Assertions.assertEquals("", deletedResponse);
    }

    @Test
    public void testFindDefaultBridge() throws RestException, IOException {
        BridgeResponse bridgeResponse =
                rc.rcvideo().v2().account("~").extension("~").bridges().default1().get();
        Assertions.assertTrue(bridgeResponse.name.contains("Video meeting"));
        Assertions.assertEquals("PMI", bridgeResponse.type);
    }

    @Test
    public void testfindBridgeUsingHostPSTPin() throws RestException, IOException {
        BridgeResponse bridgeResponse =
                rc.rcvideo()
                        .v2()
                        .account("~")
                        .extension("~")
                        .bridges()
                        .post(ConstantContent.createBridgeRequest());
        BridgeResponse bridgeResponseByhost =
                rc.rcvideo().v2().bridges().pin().pstn(bridgeResponse.pins.pstn.host).get();
        Assertions.assertEquals("RC Video Test", bridgeResponseByhost.name);
        String deletedResponse = rc.rcvideo().v2().bridges(bridgeResponse.id).delete();
        Assertions.assertEquals("", deletedResponse);
    }

    @Test
    public void testfindBridgeUsingParticipantPSTPin() throws RestException, IOException {
        BridgeResponse bridgeResponse =
                rc.rcvideo()
                        .v2()
                        .account("~")
                        .extension("~")
                        .bridges()
                        .post(ConstantContent.createBridgeRequest());
        BridgeResponse bridgeResponseByhost =
                rc.rcvideo().v2().bridges().pin().pstn(bridgeResponse.pins.pstn.participant).get();
        Assertions.assertEquals("RC Video Test", bridgeResponseByhost.name);
        String deletedResponse = rc.rcvideo().v2().bridges(bridgeResponse.id).delete();
        Assertions.assertEquals("", deletedResponse);
    }

    @Test
    public void testfindBridgeUsingWebPin() throws RestException, IOException {
        BridgeResponse bridgeResponse =
                rc.rcvideo()
                        .v2()
                        .account("~")
                        .extension("~")
                        .bridges()
                        .post(ConstantContent.createBridgeRequest());
        BridgeResponse bridgeResponseByhost =
                rc.rcvideo().v2().bridges().pin().web(bridgeResponse.pins.web).get();
        Assertions.assertEquals("RC Video Test", bridgeResponseByhost.name);
        String deletedResponse = rc.rcvideo().v2().bridges(bridgeResponse.id).delete();
        Assertions.assertEquals("", deletedResponse);
    }
}
