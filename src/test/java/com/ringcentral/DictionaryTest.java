package com.ringcentral;

import com.ringcentral.definitions.*;
import java.io.IOException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class DictionaryTest {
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
    public void testGetCountry() throws IOException, RestException {

        CountryInfoDictionaryModel c = rc.restapi().dictionary().country("46").get();
        Assertions.assertEquals("China", c.name);
    }

    @Test
    public void testListCountry() throws IOException, RestException {
        CountryListDictionaryModel r = rc.restapi().dictionary().country().list();
        Assertions.assertTrue(r.records.length > 0);
    }

    @Test
    public void testListState() throws RestException, IOException {
        GetStateListResponse getStateListResponse = rc.restapi().dictionary().state().list();
        Assertions.assertTrue(getStateListResponse.records.length > 0);
    }

    @Test
    public void testGetState() throws RestException, IOException {
        GetStateInfoResponse getStateInfoResponse = rc.restapi().dictionary().state("13").get();
        Assertions.assertEquals("Alaska", getStateInfoResponse.name);
    }

    @Test
    public void testlistTimeZone() throws RestException, IOException {
        GetTimezoneListResponse getTimezoneListResponse =
                rc.restapi().dictionary().timezone().list();
        Assertions.assertTrue(getTimezoneListResponse.records.length > 0);
    }

    @Test
    public void testGetTimeZone() throws RestException, IOException {
        TimezoneInfoBase timezoneInfoBase = rc.restapi().dictionary().timezone("2").get();
        Assertions.assertEquals("Europe/Lisbon", timezoneInfoBase.name);
    }

    @Test
    public void testlistUserRole() throws RestException, IOException {

        RolesCollectionResource rolesCollectionResource =
                rc.restapi().dictionary().userRole().list();
        Assertions.assertTrue(rolesCollectionResource.records.length > 0);
    }

    @Test
    public void testGetUserRole() throws RestException, IOException {
        RoleResource roleResource = rc.restapi().dictionary().userRole("8").get();
        Assertions.assertEquals("Manager", roleResource.displayName);
    }

    @Test
    public void testlistPermission() throws RestException, IOException {

        PermissionCollectionResource permissionCollectionResource =
                rc.restapi().dictionary().permission().list();
        Assertions.assertTrue(permissionCollectionResource.records.length > 0);
    }

    @Test
    public void testGetPermission() throws RestException, IOException {
        PermissionResource permissionResource =
                rc.restapi().dictionary().permission("AccountAdministration").get();
        Assertions.assertEquals("Account Administration", permissionResource.displayName);
    }

    @Test
    public void testlistPermissionCategory() throws RestException, IOException {

        PermissionCategoryCollectionResource permissionCategoryCollectionResource =
                rc.restapi().dictionary().permissionCategory().list();
        Assertions.assertTrue(permissionCategoryCollectionResource.records.length > 0);
    }

    @Test
    public void testGetPermissionCategory() throws RestException, IOException {
        PermissionCategoryResource permissionCategoryResource =
                rc.restapi().dictionary().permissionCategory("Analytics").get();
        Assertions.assertEquals("Analytics", permissionCategoryResource.displayName);
    }

    @Test
    public void testListLanguage() throws RestException, IOException {
        LanguageList languageList = rc.restapi().dictionary().language().list();
        Assertions.assertTrue(languageList.records.length > 0);
    }

    @Test
    public void testGetLanguage() throws RestException, IOException {
        LanguageInfo languageInfo = rc.restapi().dictionary().language("1041").get();
        Assertions.assertEquals("Japanese", languageInfo.name);
    }

    @Test
    public void testListGreeting() throws RestException, IOException {
        DictionaryGreetingList dictionaryGreetingList = rc.restapi().dictionary().greeting().list();
        Assertions.assertTrue(dictionaryGreetingList.records.length > 0);
    }

    @Test
    public void testGetGreeting() throws RestException, IOException {
        DictionaryGreetingInfo dictionaryGreetingInfo =
                rc.restapi().dictionary().greeting("66320").get();
        Assertions.assertEquals("World", dictionaryGreetingInfo.name);
    }
}
