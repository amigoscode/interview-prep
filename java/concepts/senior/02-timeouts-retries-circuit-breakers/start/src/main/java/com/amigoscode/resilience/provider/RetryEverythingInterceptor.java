package com.amigoscode.resilience.provider;

import java.io.IOException;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/**
 * "The network is unreliable, so retry." Sends the request again, up to 3 attempts in all, when it
 * fails or the answer is an error status. Any method, any error, no pause.
 */
public class RetryEverythingInterceptor implements ClientHttpRequestInterceptor {

    private static final int ATTEMPTS = 3;

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        for (int attempt = 1; ; attempt++) {
            try {
                ClientHttpResponse response = execution.execute(request, body);
                if (!response.getStatusCode().isError() || attempt == ATTEMPTS) {
                    return response;
                }
                response.close();
            } catch (IOException e) {
                if (attempt == ATTEMPTS) {
                    throw e;
                }
            }
        }
    }
}
