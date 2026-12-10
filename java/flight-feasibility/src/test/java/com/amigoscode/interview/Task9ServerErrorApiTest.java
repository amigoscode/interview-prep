package com.amigoscode.interview;

import com.amigoscode.interview.flight.FeasibilityService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

/**
 * Task 9: no handler swallows a genuine server error. A bug behind the endpoint is a 500, its
 * stack trace goes to the log, and none of it goes to the client.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
class Task9ServerErrorApiTest {

    @MockitoBean
    FeasibilityService feasibilityService;

    @Value("${local.server.port}")
    int port;

    @Test
    void aBugIsA500ThatIsLoggedAndNotShownToTheClient(CapturedOutput output) {
        given(feasibilityService.assess(any())).willThrow(new IllegalStateException("a genuine bug 4711"));

        FlightApi.Response response = new FlightApi(port).assess(FlightApi.flight());

        assertThat(response.status()).isEqualTo(500);
        assertThat(response.body()).doesNotContain("a genuine bug 4711", "IllegalStateException", "\tat ");
        assertThat(output.getAll()).contains("IllegalStateException: a genuine bug 4711");
    }
}
