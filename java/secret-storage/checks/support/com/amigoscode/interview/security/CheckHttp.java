package com.amigoscode.interview.security;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Sends real HTTP requests to the running app, exactly as curl would, so the whole filter chain is
 * exercised. Shared by the checks for Tasks 2 to 6.
 */
public final class CheckHttp {

    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    private CheckHttp() {
    }

    /** GET {@code path} on localhost:{@code port}; a null {@code authorization} sends no header. */
    public static HttpResponse<String> get(int port, String path, String authorization) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** An {@code Authorization: Basic ...} value, the credentials encoded as UTF-8. */
    public static String basic(String credentials) {
        return basic(credentials, StandardCharsets.UTF_8);
    }

    public static String basic(String credentials, Charset charset) {
        return "Basic " + encode(credentials, charset);
    }

    public static String encode(String credentials) {
        return encode(credentials, StandardCharsets.UTF_8);
    }

    private static String encode(String credentials, Charset charset) {
        return Base64.getEncoder().encodeToString(credentials.getBytes(charset));
    }

}
