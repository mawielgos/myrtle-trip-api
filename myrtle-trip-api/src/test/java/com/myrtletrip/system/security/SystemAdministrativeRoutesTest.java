package com.myrtletrip.system.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;

class SystemAdministrativeRoutesTest {
    private static final String USER = "aaaaaaaa-aaaa-4aaa-aaaa-aaaaaaaaaaaa";
    private boolean matches(String method,String path) {
        return SystemAdministrativeRoutes.matches(new MockHttpServletRequest(method,path));
    }
    @Test void invitationsAreOnlyExplicitPostRoutes() {
        assertTrue(matches("POST","/api/system/invitations"));
        assertTrue(matches("POST","/api/system/users/"+USER+"/resend-invitation"));
        for (String method : new String[]{"GET","PUT","PATCH","DELETE"})
            assertFalse(matches(method,"/api/system/invitations"));
        for (String method : new String[]{"GET","PUT","PATCH","DELETE"})
            assertFalse(matches(method,"/api/system/users/"+USER+"/resend-invitation"));
    }
    @Test void malformedOrExtendedInvitationPathsRemainDenied() {
        for (String path : new String[]{"/api/system/invitations/","/api/system/invitations/anything",
                "/api/system/users/not-a-uuid/resend-invitation",
                "/api/system/users/"+USER+"/resend-invitation/extra"})
            assertFalse(matches("POST",path));
    }
}
