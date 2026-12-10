package com.amigoscode.interview;

import com.jayway.jsonpath.JsonPath;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Shared by the checks that call the endpoint. It posts JSON to
 * {@code POST /api/flights/feasibility} on the test's random port, the way the interviewer would,
 * and reads only {@code feasible} and {@code feedback} from the answer.
 *
 * <p>Most flights here run along the equator, where the Haversine distance is exactly
 * {@code 6371 km * (degrees in radians)}. Each one sits at least 50 km and one minute away from a
 * limit, so the checks hold whichever way you read the boundaries. Take-off times avoid 23:00-05:00
 * and eastbound flights over 10,000 km take off before 09:00, so they also hold if you added one of
 * Task 10's rules.
 */
final class CheckFlightApi {

    // Degrees of longitude along the equator, and the distance they give.
    static final double KM_2_947 = 26.5;
    static final double KM_3_058 = 27.5;
    static final double KM_7_950 = 71.5;
    static final double KM_8_062 = 72.5;
    static final double KM_8_951 = 80.5;
    static final double KM_9_062 = 81.5;
    static final double KM_11_953 = 107.5;
    static final double KM_12_065 = 108.5;

    static final double BARCELONA_LAT = 41.3851, BARCELONA_LON = 2.1734;
    static final double LONDON_LAT = 51.5074, LONDON_LON = -0.1278;
    static final double TOKYO_LAT = 35.6762, TOKYO_LON = 139.6503;
    static final double LOS_ANGELES_LAT = 34.0522, LOS_ANGELES_LON = -118.2437;

    private static final double EQUATOR_START_LONGITUDE = 10.0;

    private final HttpClient client = HttpClient.newHttpClient();
    private final URI uri;

    CheckFlightApi(int port) {
        this.uri = URI.create("http://localhost:" + port + "/api/flights/feasibility");
    }

    Response assess(Flight flight, String... headers) {
        return post(flight.json(), headers);
    }

    Response post(String body, String... headers) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        for (int i = 0; i + 1 < headers.length; i += 2) {
            request.setHeader(headers[i], headers[i + 1]);
        }
        try {
            HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), response.body(),
                    response.headers().firstValue("Content-Type").orElse(""));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** A valid, feasible flight unless a check changes it: 111 km east along the equator at 10:00. */
    static Flight flight() {
        return new Flight()
                .set("flightNumber", "IB2570")
                .set("takeOffTime", "10:00")
                .set("passengers", 100)
                .from(0.0, EQUATOR_START_LONGITUDE)
                .to(0.0, EQUATOR_START_LONGITUDE + 1);
    }

    /** Along the equator, heading east. */
    static Flight eastbound(double degrees) {
        return flight().to(0.0, EQUATOR_START_LONGITUDE + degrees);
    }

    /** Along the equator, heading west. */
    static Flight westbound(double degrees) {
        return flight().to(0.0, EQUATOR_START_LONGITUDE - degrees);
    }

    static void assertFeasible(Response response) {
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        assertThat(response.feasible()).as(response.body()).isTrue();
        assertThat(response.feedback()).as(response.body()).isEmpty();
    }

    /** Infeasible, with exactly {@code messages} feedback messages: one per broken condition. */
    static void assertInfeasible(Response response, int messages) {
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        assertThat(response.feasible()).as(response.body()).isFalse();
        assertThat(response.feedback()).as(response.body())
                .hasSize(messages)
                .allSatisfy(message -> assertThat(message).isNotBlank());
    }

    static final class Flight {

        private final Map<String, String> fields = new LinkedHashMap<>();

        Flight set(String field, String value) {
            fields.put(field, "\"" + value + "\"");
            return this;
        }

        Flight set(String field, Number value) {
            fields.put(field, String.format(Locale.ROOT, "%s", value));
            return this;
        }

        /** Puts the value into the JSON as is, e.g. {@code null} or a wrongly typed value. */
        Flight raw(String field, String json) {
            fields.put(field, json);
            return this;
        }

        Flight without(String field) {
            fields.remove(field);
            return this;
        }

        Flight at(String takeOffTime) {
            return set("takeOffTime", takeOffTime);
        }

        Flight passengers(int passengers) {
            return set("passengers", passengers);
        }

        Flight from(double latitude, double longitude) {
            return set("departureLatitude", latitude).set("departureLongitude", longitude);
        }

        Flight to(double latitude, double longitude) {
            return set("arrivalLatitude", latitude).set("arrivalLongitude", longitude);
        }

        String json() {
            return fields.entrySet().stream()
                    .map(field -> "\"" + field.getKey() + "\":" + field.getValue())
                    .collect(Collectors.joining(",", "{", "}"));
        }
    }

    record Response(int status, String body, String contentType) {

        boolean feasible() {
            return JsonPath.read(body, "$.feasible");
        }

        List<String> feedback() {
            return JsonPath.read(body, "$.feedback");
        }
    }
}
