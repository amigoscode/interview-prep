package com.amigoscode.sqsvisibility.demo;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;

/** Where ElasticMQ and Postgres are. Same defaults as application.properties. */
final class Services {

    static final String SQS_ENDPOINT = env("SQS_ENDPOINT", "http://localhost:9325");
    static final String DB_URL = env("DB_URL", "jdbc:postgresql://localhost:5465/jobs");
    static final String DB_USER = env("DB_USER", "jobs");
    static final String DB_PASSWORD = env("DB_PASSWORD", "jobs");

    private Services() {
    }

    static Connection connect() throws SQLException {
        return DriverManager.getConnection(DB_URL, DB_USER, DB_PASSWORD);
    }

    /** An SqsClient for ./inspect. DEV ONLY placeholder credentials: ElasticMQ does not check them. */
    static SqsClient sqsClient() {
        return SqsClient.builder()
                .endpointOverride(URI.create(SQS_ENDPOINT))
                .region(Region.EU_WEST_2)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create("dev-only-not-a-real-key", "dev-only-not-a-real-secret")))
                .build();
    }

    /** Returns false, after printing what to do, when ElasticMQ or Postgres is not reachable. */
    static boolean areUp() {
        URI sqs = URI.create(SQS_ENDPOINT);
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(sqs.getHost(), sqs.getPort()), 2000);
        } catch (IOException e) {
            return explain("ElasticMQ (the SQS emulator) at " + SQS_ENDPOINT, e.getMessage());
        }
        try (Connection ignored = connect()) {
            return true;
        } catch (SQLException e) {
            return explain("Postgres at " + DB_URL, e.getMessage().lines().findFirst().orElse(""));
        }
    }

    private static boolean explain(String what, String reason) {
        System.out.println();
        System.out.println("Cannot reach " + what);
        System.out.println("Start it first, from this folder:");
        System.out.println();
        System.out.println("    docker compose up -d");
        System.out.println();
        System.out.println("(" + reason + ")");
        return false;
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
