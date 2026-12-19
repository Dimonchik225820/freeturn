package dev.freeturn.client.admin;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ErrorBodiesTest {
    @Test
    public void mapsServerCodes() {
        assertEquals(AdminException.Kind.NOT_FOUND, kind("{\"error\":{\"code\":\"not_found\",\"message\":\"x\"}}"));
        assertEquals(AdminException.Kind.CONFLICT, kind("{\"error\":{\"code\":\"already_exists\",\"message\":\"x\"}}"));
        assertEquals(AdminException.Kind.INVALID, kind("{\"error\":{\"code\":\"invalid_request\",\"message\":\"x\"}}"));
        assertEquals(AdminException.Kind.INVALID, kind("{\"error\":{\"code\":\"too_large\",\"message\":\"x\"}}"));
        assertEquals(AdminException.Kind.AUTH, kind("{\"error\":{\"code\":\"unauthorized\",\"message\":\"x\"}}"));
        assertEquals(AdminException.Kind.SERVER, kind("{\"error\":{\"code\":\"internal\",\"message\":\"x\"}}"));
    }

    @Test
    public void keepsMessageAndFallsBackOnPlainText() {
        AdminException e = ErrorBodies.toException("{\"error\":{\"code\":\"invalid_request\",\"message\":\"bad days\"}}",
                AdminException.Kind.SERVER);
        assertEquals("bad days", e.getMessage());
        AdminException plain = ErrorBodies.toException("permission denied\n", AdminException.Kind.SERVER);
        assertEquals(AdminException.Kind.SERVER, plain.kind());
        assertEquals("permission denied", plain.getMessage());
        assertEquals(AdminException.Kind.SERVER, ErrorBodies.toException(null, AdminException.Kind.SERVER).kind());
    }

    private static AdminException.Kind kind(String body) {
        return ErrorBodies.toException(body, AdminException.Kind.SERVER).kind();
    }
}
