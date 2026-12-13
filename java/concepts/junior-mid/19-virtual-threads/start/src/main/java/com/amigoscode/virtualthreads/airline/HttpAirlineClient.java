package com.amigoscode.virtualthreads.airline;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Calls the airline over HTTP. {@code quote} blocks: the calling thread waits for the answer. On a
 * platform thread that is an OS thread doing nothing for half a second. On a virtual thread the JVM
 * unmounts it while it waits, and the carrier thread serves someone else. Nothing to change here.
 */
@Component
public class HttpAirlineClient implements AirlineClient {

    private final RestClient http;
    private final Set<String> callerThreads = ConcurrentHashMap.newKeySet();

    public HttpAirlineClient(FakeAirline airline) {
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                // The JDK client's own helper tasks run on virtual threads, so they do not add
                // platform threads to what the demo counts.
                .executor(Executors.newVirtualThreadPerTaskExecutor())
                .build();
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(client);
        requests.setReadTimeout(Duration.ofSeconds(30));
        this.http = RestClient.builder().baseUrl(airline.baseUri().toString()).requestFactory(requests).build();
    }

    @Override
    public AirlineQuote quote(String route) {
        Thread caller = Thread.currentThread();
        callerThreads.add((caller.isVirtual() ? "virtual " : "platform ") + caller.getName());
        try {
            return http.get()
                    .uri("/quote?route={route}", route)
                    .retrieve()
                    .onStatus(status -> status.value() == HttpStatus.TOO_MANY_REQUESTS.value(), (request, response) -> {
                        throw new AirlineBusyException("The airline answered 429 Too Many Requests for " + route);
                    })
                    .body(AirlineQuote.class);
        } catch (AirlineBusyException e) {
            throw e;
        } catch (RestClientException e) {
            throw new AirlineUnavailableException("The airline did not answer for " + route + ": " + e.getMessage(), e);
        }
    }

    /** "virtual tomcat-handler-12" or "platform airline-pool-3": one entry per thread that called the airline. */
    public Set<String> callerThreads() {
        return Set.copyOf(callerThreads);
    }

    public void resetCallerThreads() {
        callerThreads.clear();
    }
}
