package com.amigoscode.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.ratelimit.ratelimit.ClientAddress;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** Task 6. A unit test: MockHttpServletRequest is a plain request object from spring-test, not a mock library. */
@Tag("task6")
class ClientAddressTest {

    @Test
    @DisplayName("Client address: behind your own proxy, X-Forwarded-For is read from the right, so a value the client made up is ignored")
    void readsForwardedForFromTheRight() {
        ClientAddress clientAddress = new ClientAddress(List.of("10.0.0.5"));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.5");
        // The client sent "X-Forwarded-For: 198.51.100.1"; the proxy appended the address it saw.
        request.addHeader("X-Forwarded-For", "198.51.100.1, 203.0.113.7");

        assertThat(clientAddress.of(request)).as("client address").isEqualTo("203.0.113.7");
    }
}
