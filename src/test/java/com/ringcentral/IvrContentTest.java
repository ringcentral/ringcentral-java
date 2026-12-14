package com.ringcentral;

import com.ringcentral.definitions.Attachment;
import com.ringcentral.definitions.CreateIVRPromptRequest;
import com.ringcentral.definitions.IvrPrompts;
import com.ringcentral.definitions.PromptInfo;
import com.ringcentral.definitions.UpdateIVRPromptRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

public class IvrContentTest {
    @Test
    public void downloadIVRPromptContent() throws IOException, RestException {
        RestClient rc =
                new RestClient(
                        System.getenv("RINGCENTRAL_CLIENT_ID"),
                        System.getenv("RINGCENTRAL_CLIENT_SECRET"),
                        System.getenv("RINGCENTRAL_SERVER_URL"));

        rc.authorize(System.getenv("RINGCENTRAL_JWT_TOKEN"));

        IvrPrompts ivrPrompts = rc.restapi().account().ivrPrompts().list();
        PromptInfo promptInfo = rc.restapi().account().ivrPrompts(ivrPrompts.records[0].id).get();
        Assertions.assertNotNull(promptInfo.id);
        Assertions.assertEquals(promptInfo.id, ivrPrompts.records[0].id);

        byte[] bytes = rc.get(promptInfo.contentUri).bytes();
        Assertions.assertTrue(bytes.length > 0);
        rc.revoke();
    }

    @Test
    public void createIVRPromptContent() throws IOException, RestException {
        RestClient rc =
                new RestClient(
                        System.getenv("RINGCENTRAL_CLIENT_ID"),
                        System.getenv("RINGCENTRAL_CLIENT_SECRET"),
                        System.getenv("RINGCENTRAL_SERVER_URL"));

        rc.authorize(System.getenv("RINGCENTRAL_JWT_TOKEN"));

        rc.restapi()
                .account()
                .ivrPrompts()
                .post(
                        new CreateIVRPromptRequest()
                                .name("Uploaded via API")
                                .attachment(
                                        new Attachment()
                                                .contentType("audio/mpeg")
                                                .filename("test.mp3")
                                                .content(
                                                        Files.readAllBytes(
                                                                Paths.get(
                                                                        "./src/test/resources/test.mp3")))));

        rc.revoke();
    }

    @Test
    public void updateIVRPromptContent() throws IOException, RestException {
        RestClient rc =
                new RestClient(
                        System.getenv("RINGCENTRAL_CLIENT_ID"),
                        System.getenv("RINGCENTRAL_CLIENT_SECRET"),
                        System.getenv("RINGCENTRAL_SERVER_URL"));

        rc.authorize(System.getenv("RINGCENTRAL_JWT_TOKEN"));

        IvrPrompts ivrPrompts = rc.restapi().account().ivrPrompts().list();
        PromptInfo promptInfo = rc.restapi().account().ivrPrompts(ivrPrompts.records[0].id).get();
        Assertions.assertNotNull(promptInfo.id);

        rc.restapi()
                .account()
                .ivrPrompts(promptInfo.id)
                .put(new UpdateIVRPromptRequest().filename("test.mp3"));

        rc.revoke();
    }
}
